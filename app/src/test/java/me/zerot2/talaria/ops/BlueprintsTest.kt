package me.zerot2.talaria.ops

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.Assert.assertEquals
import org.junit.Test

class BlueprintsTest {
    @Test fun fillsTheSelectedProfilesFormWithoutLeakingOtherFields() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { server ->
            server.api["/api/cron/blueprints"] = { url ->
                assertEquals("work", url.queryParameter("profile"))
                FakeDashboard.json(200, """{"blueprints":[{"key":"morning","title":"Morning","fields":[
                    {"name":"time","type":"time","label":"Time","default":"08:00"},
                    {"name":"deliver","type":"enum","label":"Where","options":["local","origin"],"strict":false}
                ]}]}""")
            }
            server.routes["/api/cron/blueprints/instantiate"] = { call ->
                assertEquals("POST", call.method)
                assertEquals("work", call.url.queryParameter("profile"))
                assertEquals(Json.parseToJsonElement("""{"blueprint":"morning","values":{"time":"09:00","deliver":"other"}}"""),
                    Json.parseToJsonElement(call.body.utf8()))
                FakeDashboard.json(200, """{"id":"new"}""")
            }
            val api = Blueprints(fixture.api, "work")
            val blueprint = api.list().single()
            assertEquals("08:00", blueprint.fields.first().initial)
            assertEquals("new", api.create(blueprint, mapOf("time" to "09:00", "deliver" to "other", "from_old_form" to "omit")))
        }
    }
}
