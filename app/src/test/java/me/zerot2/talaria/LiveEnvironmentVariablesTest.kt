package me.zerot2.talaria

import java.net.InetAddress
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.management.EnvironmentVariables
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.EnvironmentAccessClosed
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveEnvironmentVariablesTest {
    private val qaUrl = System.getenv("TALARIA_LIVE_URL").orEmpty()
    private val qaContainer = System.getenv("TALARIA_LIVE_CONTAINER").orEmpty()

    @Test fun secureEditorChangesOnlyTheDockerQaProfileAndCleansUp() = runBlocking {
        assumeTrue("Requires the Docker QA lane", qaContainer in setOf("talaria-qa", "talaria-qa-0236"))
        val destination = qaUrl.toHttpUrl()
        check(destination.host == "127.0.0.1" && destination.scheme == "http")
        verifyQaContainer(destination.port)

        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = newHttpClient().newBuilder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()

        MockWebServer().use { proxy ->
            proxy.useHttps(serverTls.sslSocketFactory())
            proxy.dispatcher = QaProxy(destination)
            proxy.start(InetAddress.getByName("127.0.0.1"), 0)
            val auth = AuthApi(client)
            val session = Session(auth, MemoryStore(), SignInFlow(auth))
            val api = DashboardApi(client, session)
            session.restore()
            session.signIn(ServerAddress.parse("https://127.0.0.1:${proxy.port}"),
                checkNotNull(System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME")),
                checkNotNull(System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD")))
            fun owner() = session.state.value as SessionState.SignedIn
            val key = "TALARIA_QA_ENV_" + UUID.randomUUID().toString().replace("-", "").uppercase()
            var needsCleanup = false
            try {
                session.setProfile("work")
                val editor = EnvironmentVariables(api, owner(), "work")
                assertTrue(runCatching { editor.list() }.exceptionOrNull() is EnvironmentAccessClosed)
                session.setEnvironmentEditor(owner(), true)
                assertFalse(editor.list().containsKey(key))
                needsCleanup = true
                editor.save(key, " fixture value ", adding = true)
                val configured = editor.list().getValue(key)
                assertTrue(configured.isSet && configured.custom)
                assertEquals(" fixture value ", editor.reveal(key))

                session.setProfile("default")
                assertTrue(runCatching { editor.list() }.exceptionOrNull() is EnvironmentAccessClosed)
                assertFalse(EnvironmentVariables(api, owner(), "default").list().containsKey(key))

                session.setProfile("work")
                editor.save(key, "updated fixture", adding = false)
                assertEquals("updated fixture", editor.reveal(key))
                editor.remove(key)
                assertFalse(editor.list().containsKey(key))
                needsCleanup = false
            } finally {
                try {
                    if (needsCleanup) {
                        session.setProfile("work")
                        EnvironmentVariables(api, owner(), "work").remove(key)
                    }
                } finally {
                    session.signOut()
                }
            }
        }
    }

    private fun verifyQaContainer(port: Int) {
        val format = "{{.State.Running}}|{{index .Config.Labels \"me.zerot2.talaria.test-env\"}}|{{range .Mounts}}{{.Type}}:{{.Name}}:{{.Destination}};{{end}}|" +
            "{{range (index .HostConfig.PortBindings \"9119/tcp\")}}{{.HostIp}}:{{.HostPort}}{{end}}"
        val process = ProcessBuilder("docker", "inspect", "--type=container", "--format", format, qaContainer).start()
        val configuration = process.inputStream.bufferedReader().use { it.readText().trim() }
        check(process.waitFor() == 0 && configuration == "true|1|volume:$qaContainer-data:/opt/data;|127.0.0.1:$port") {
            "Expected a running QA container with an isolated named volume and loopback port"
        }
    }

    /** TLS terminates in the test. Only the QA Docker mapping can receive its requests. */
    private class QaProxy(private val destination: okhttp3.HttpUrl) : Dispatcher() {
        private val upstream = newHttpClient()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath
            if (path !in allowedPaths) return MockResponse.Builder().code(404).build()
            val url = destination.newBuilder().encodedPath(path).encodedQuery(request.url.encodedQuery).build()
            val body = if (request.method in setOf("GET", "HEAD")) null else (request.body ?: ByteString.EMPTY).toRequestBody()
            val forwarded = Request.Builder().url(url).method(request.method, body)
            for (header in listOf("Authorization", "Cookie", "Content-Type", "Cache-Control")) {
                request.headers[header]?.let { forwarded.header(header, it) }
            }
            upstream.newCall(forwarded.build()).execute().use { answer ->
                val result = MockResponse.Builder().code(answer.code)
                for (header in listOf("Set-Cookie", "Content-Type", "Location", "Cache-Control")) {
                    answer.headers.values(header).forEach { result.addHeader(header, it) }
                }
                return result.body(answer.body.string()).build()
            }
        }

        private val allowedPaths = setOf("/api/health", "/api/auth/providers", "/auth/native/authorize", "/auth/password-login",
            "/auth/native/token", "/auth/native/refresh", "/api/auth/me", "/auth/logout", "/api/env", "/api/env/reveal")
    }

}
