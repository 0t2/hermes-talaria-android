package me.zerot2.talaria.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerAddressTest {
    private fun problemOf(input: String): AddressProblem =
        try {
            ServerAddress.parse(input)
            fail("Expected \"$input\" to be refused")
            throw AssertionError()
        } catch (e: AddressException) {
            e.problem
        }

    @Test
    fun keepsAnExplicitAddressAndDropsTrailingSlashes() {
        assertEquals("http://10.0.2.2:9119", ServerAddress.parse(" http://10.0.2.2:9119/ ").value)
        assertEquals("https://hermes.example.com", ServerAddress.parse("https://hermes.example.com").value)
        assertEquals("https://example.com/hermes", ServerAddress.parse("https://example.com/hermes//").value)
    }

    @Test
    fun aMissingSchemeBecomesHttpForLocalHostsAndHttpsOtherwise() {
        assertEquals("http://100.101.102.103:9119", ServerAddress.parse("100.101.102.103:9119").value)
        assertEquals("http://mymac:9119", ServerAddress.parse("mymac:9119").value)
        assertEquals("http://mymac.tail1234.ts.net:9119", ServerAddress.parse("mymac.tail1234.ts.net:9119").value)
        assertEquals("https://hermes.example.com", ServerAddress.parse("hermes.example.com").value)
        assertEquals("https://hermes.example.com:8443", ServerAddress.parse("hermes.example.com:8443").value)
    }

    @Test
    fun fullWidthCharactersFromAChineseKeyboardAreReadAsAscii() {
        assertEquals("http://10.0.2.2:9119", ServerAddress.parse("http\uFF1A\uFF0F\uFF0F10\u30020\uFF0E2.2\uFF1A9119\u3000").value)
        assertEquals("http://100.64.0.1:9119", ServerAddress.parse("\uFF11\uFF10\uFF10.64.0.1\uFF1A9119").value)
        assertEquals(AddressProblem.NEEDS_HTTPS, problemOf("http\uFF1A//example.com\uFF1A9119"))
    }

    @Test
    fun plainHttpIsRefusedForPublicHosts() {
        assertEquals(AddressProblem.NEEDS_HTTPS, problemOf("http://hermes.example.com:9119"))
        assertEquals(AddressProblem.NEEDS_HTTPS, problemOf("http://8.8.8.8:9119"))
        // 100.128.0.0 is just outside the CGNAT range Tailscale uses.
        assertEquals(AddressProblem.NEEDS_HTTPS, problemOf("http://100.128.0.1:9119"))
        // A public name that merely starts like a private address.
        assertEquals(AddressProblem.NEEDS_HTTPS, problemOf("http://10.0.0.1.example.com"))
    }

    @Test
    fun recognisesLocalHosts() {
        val local = listOf(
            "localhost", "127.0.0.1", "10.0.2.2", "172.16.0.1", "172.31.255.255", "192.168.1.20",
            "100.64.0.1", "100.127.255.254", "169.254.1.1", "mymac", "nas.local", "box.tail1234.ts.net",
            "::1", "fd7a:115c:a1e0::1", "fe80::1",
        )
        local.forEach { assertTrue(it, ServerAddress.isLocalHost(it)) }

        val public = listOf(
            "example.com", "172.32.0.1", "192.169.1.1", "100.63.255.255", "010.0.0.1",
            "2001:db8::1", "ts.net.example.com", "1234",
        )
        public.forEach { assertFalse(it, ServerAddress.isLocalHost(it)) }
    }

    @Test
    fun refusesWhatIsNotADashboardAddress() {
        assertEquals(AddressProblem.EMPTY, problemOf("   "))
        assertEquals(AddressProblem.INVALID, problemOf("ftp://10.0.2.2"))
        assertEquals(AddressProblem.INVALID, problemOf("http://user:pw@10.0.2.2:9119"))
        assertEquals(AddressProblem.INVALID, problemOf("http://10.0.2.2:9119/?x=1"))
        assertEquals(AddressProblem.INVALID, problemOf("http://10.0.2.2:9119/#top"))
        assertEquals(AddressProblem.INVALID, problemOf("http://"))
    }

    @Test
    fun routesAreAppendedAfterAPathPrefix() {
        val server = ServerAddress.parse("https://example.com/hermes/")
        assertEquals("https://example.com/hermes/api/health", server.url("/api/health").build().toString())
        assertEquals(
            "http://10.0.2.2:9119/api/ws?ticket=a%2Bb",
            ServerAddress.parse("10.0.2.2:9119").url("/api/ws").addQueryParameter("ticket", "a+b").build().toString(),
        )
    }

    @Test
    fun anAddressOnTheHomeNetworkIsToldFromThisDeviceAndFromATailnet() {
        // What Android 17 asks the "local network" permission for.
        val onLan = listOf("192.168.1.20", "10.0.0.5", "172.16.4.1", "172.31.255.254", "169.254.10.1", "nas.local", "fe80::1", "fd12:3456:789a::1")
        onLan.forEach { assertTrue(it, ServerAddress.isOnLocalNetwork(it)) }
        // This device, a tailnet (which is a VPN), the public internet, and names that say nothing.
        val notLan = listOf("localhost", "127.0.0.1", "::1", "100.101.102.103", "mymac.tailnet-name.ts.net", "fd7a:115c:a1e0::1", "172.32.0.1", "example.com", "8.8.8.8", "mymac", "010.0.0.1")
        notLan.forEach { assertFalse(it, ServerAddress.isOnLocalNetwork(it)) }
        assertTrue(ServerAddress.parse("http://192.168.1.20:9119").onLocalNetwork)
        assertFalse(ServerAddress.parse("http://100.64.0.7:9119").onLocalNetwork)
    }
}
