package me.zerot2.talaria

import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.zerot2.talaria.gateway.RpcException
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two stock standalone Dashboard WebSockets. Only containers created by this test can be stopped. */
class LiveRoomFailoverTest {
    private class Host : AutoCloseable {
        private val password = UUID.randomUUID().toString()
        private fun docker(vararg args: String): String {
            val builder = ProcessBuilder(listOf("docker") + args)
            builder.environment().putAll(mapOf("HERMES_DASHBOARD_BASIC_AUTH_USERNAME" to "tester",
                "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD" to password, "HERMES_DASHBOARD_BASIC_AUTH_SECRET" to password))
            val process = builder.redirectErrorStream(true).start()
            try {
                check(process.waitFor(60, TimeUnit.SECONDS)) { "Docker timed out: " + args.first() }
                val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
                check(process.exitValue() == 0) { "Docker failed: " + args.first() + " " + output.replace(password, "[redacted]") }
                return output
            } finally { if (process.isAlive) process.destroyForcibly() }
        }

        private val id = docker("create", "--label", "me.zerot2.talaria.test-env=replica", "--user", "hermes",
            "-p", "127.0.0.1::9119", "-e", "HERMES_HOME=/tmp/replica-test",
            "-e", "HERMES_DASHBOARD_BASIC_AUTH_USERNAME", "-e", "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD",
            "-e", "HERMES_DASHBOARD_BASIC_AUTH_SECRET", "--entrypoint", "sh", "nousresearch/hermes-agent:v0.23.5",
            "-ec", "mkdir -p /tmp/replica-test/profiles/ops; touch /tmp/replica-test/profiles/ops/config.yaml; " +
                "exec /opt/hermes/.venv/bin/hermes dashboard --host 0.0.0.0 --port 9119 --no-open").lineSequence().last()
        suspend fun start(): AuthorityTestHost {
            docker("start", id)
            val url = "http://" + docker("port", id, "9119/tcp").lineSequence().first()
            withTimeout(90_000) {
                while (true) {
                    val connection = URL("$url/api/health").openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 1000
                        connection.readTimeout = 1000
                        if (connection.responseCode == 200) break
                    } catch (_: java.io.IOException) {
                        // The port is published before the application accepts requests.
                    } finally { connection.disconnect() }
                    delay(250)
                }
            }
            return AuthorityTestHost.login(url, "tester", password)
        }
        fun stop() { docker("stop", "--time", "5", id) }
        override fun close() { docker("rm", "--force", "--volumes", id) }
    }

    @Test fun takeoverPreservesHistoryAndFencesTheReturningWriter() = runBlocking {
        assumeTrue(System.getenv("TALARIA_ROOM_FAILOVER_TEST") == "1")
        Host().use { original -> Host().use { replica ->
            val source = original.start()
            val target = replica.start()
            val room = UUID.randomUUID().toString()
            fun params(vararg fields: Pair<String, JsonElement>) = JsonObject(mapOf("room_id" to JsonPrimitive(room), *fields))
            suspend fun AuthorityTestHost.log() = rpc("groups.log", params(), requireAuthority = false)
            for (host in listOf(source, target)) {
                val advertised = host.room("groups.capabilities").getValue("methods").jsonArray.map { it.jsonPrimitive.content }
                assertTrue(advertised.containsAll(listOf("groups.replicate","groups.replica_state","groups.promote","groups.demote")))
            }
            val members = buildJsonArray {
                for (profile in listOf("default", "ops")) addJsonObject {
                    put("profile", profile); put("member_id", profile); put("handle", profile)
                }
            }
            source.room("groups.create", "room_id" to room, "name" to "Replica test", "members" to members.toString())
            source.rpc("groups.rename", params("event_id" to JsonPrimitive(UUID.randomUUID().toString()), "name" to JsonPrimitive("Original history")), false)
            val page = source.log()
            val prefix = page.getValue("events").jsonArray
            assertTrue(prefix.any { it.jsonObject["kind"] == JsonPrimitive("room.renamed") })
            val ingest = params("room_name" to JsonPrimitive("Original history"), "members" to members, "page" to page)
            target.rpc("groups.replicate", ingest, false)
            target.rpc("groups.replicate", ingest, false)
            val state = target.room("groups.replica_state", "room_id" to room)
            assertEquals(prefix.last().jsonObject["seq"], state.getValue("last_seq"))
            assertEquals(page.getValue("authority"), state.getValue("authority"))
            original.stop()
            val takeover = target.room("groups.promote", "room_id" to room, "confirm" to "true")
            val old = page.getValue("authority").jsonObject
            val epoch = takeover.getValue("authority_epoch").jsonPrimitive.long
            assertEquals(old.getValue("epoch").jsonPrimitive.long + 1, epoch)
            assertEquals(old["gateway_id"], takeover.getValue("previous_gateway_id"))
            val newLog = target.log()
            val owner = newLog.getValue("authority").jsonObject.getValue("gateway_id").jsonPrimitive.content
            assertNotEquals(old.getValue("gateway_id").jsonPrimitive.content, owner)
            val after = newLog.getValue("events").jsonArray
            assertEquals(prefix.toList(), after.take(prefix.size))
            assertEquals(listOf("authority.claimed"), after.drop(prefix.size).map { it.jsonObject.getValue("kind").jsonPrimitive.content })
            target.rpc("groups.rename", params("event_id" to JsonPrimitive(UUID.randomUUID().toString()), "name" to JsonPrimitive("New authority")), false)
            val committed = target.log().getValue("events").jsonArray
            assertEquals(after.last().jsonObject.getValue("seq").jsonPrimitive.long + 1,
                committed.last().jsonObject.getValue("seq").jsonPrimitive.long)
            val returned = original.start()
            returned.room("groups.demote", "room_id" to room, "observed_gateway_id" to owner, "observed_epoch" to epoch.toString())
            val fenced = returned.log().getValue("events").jsonArray
            assertEquals(JsonPrimitive("authority.lost"), fenced.last().jsonObject["kind"])
            try {
                returned.rpc("groups.send", params("event_id" to JsonPrimitive(UUID.randomUUID().toString()),
                    "payload" to buildJsonObject { put("text", "Stale write"); put("thread_id", "main") }), false)
                fail("Stale authority accepted a message")
            } catch (e: RpcException) {
                assertEquals(4111, e.code)
                assertEquals(JsonPrimitive("authority_conflict"), e.data?.jsonObject?.get("reason"))
                assertEquals(JsonPrimitive(false), e.data?.jsonObject?.get("admitted"))
            }
            assertEquals(fenced, returned.log().getValue("events"))
            assertEquals(committed, target.log().getValue("events"))
        } }
    }
}
