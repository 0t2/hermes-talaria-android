package me.zerot2.talaria

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.providers.WebsiteVault
import me.zerot2.talaria.providers.ProvidersApi
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveCredentialTest {
    @Test fun websiteLoginsAreScopedAndCanBeRemoved() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val profile = System.getenv("TALARIA_LIVE_BOT").orEmpty().ifEmpty { "alice" }
        val vault = WebsiteVault(session, http, profile)
        val site = "https://qa-" + java.util.UUID.randomUUID() + ".invalid"
        val other = WebsiteVault(session, http, "default")
        try {
            val providers = ProvidersApi(DashboardApi(http, session), profile)
            val spare = me.zerot2.talaria.providers.keyProviders(providers.env()).first { !it.isSet }
            val root = ProvidersApi(DashboardApi(http, session), "default")
            val original = root.env()[spare.variable]?.isSet
            providers.setKey(spare.variable, "talaria-qa-public-fixture")
            try {
                assertTrue(providers.env().getValue(spare.variable).isSet)
                assertEquals(original, root.env()[spare.variable]?.isSet)
            } finally { providers.removeKey(spare.variable) }
            assertFalse(providers.env().getValue(spare.variable).isSet)
            vault.add(site, "reader", "public-fixture")
            val login = vault.list().single { it.origin == site }
            try {
                assertFalse(other.list().any { it.origin == site })
            } finally { vault.remove(login) }
            assertFalse(vault.list().any { it.origin == site })
        } finally { session.signOut() }
    }
}
