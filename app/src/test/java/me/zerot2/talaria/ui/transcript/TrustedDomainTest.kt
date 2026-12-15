package me.zerot2.talaria.ui.transcript

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrustedDomainTest {
    @Test fun trustIsForAnExactHttpsHostAndPortOnly() {
        assertEquals("docs.example.org", trustableHost("https://Docs.example.org:443/path?q=secret#section"))
        assertEquals("docs.example.org", trustableHost("https://docs.example.org/another"))
        assertEquals("docs.example.org:8443", trustableHost("https://docs.example.org:8443/"))
        assertEquals("sub.docs.example.org", trustableHost("https://sub.docs.example.org/"))
        assertEquals("docs.example.org.evil.test", trustableHost("https://docs.example.org.evil.test"))
    }

    @Test fun invalidOrAmbiguousUrlsNeverSkipThePrompt() {
        for (url in listOf("http://example.org", "file:///tmp/doc", "javascript:alert(1)", "//example.org",
            "https://name:secret@example.org", "https://example.org@other.test", "https://example.org:",
            "https://example.org:65536", "https://example.org\\@other.test", "https:///example.org")) {
            assertNull(url, trustableHost(url))
        }
    }
}
