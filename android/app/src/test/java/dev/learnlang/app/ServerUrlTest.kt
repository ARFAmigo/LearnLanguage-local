package dev.learnlang.app

import dev.learnlang.app.data.normalizeServerUrl
import org.junit.Assert.*
import org.junit.Test

class ServerUrlTest {
    private val host = "my-mac.tail1234.ts.net"

    @Test fun missingSchemeGetsHttps() {
        val r = normalizeServerUrl("  $host ")
        assertEquals("https://$host", r.url)
        assertEquals(1, r.fixes.size)
    }

    @Test fun commonMistakesAreFixed() {
        assertEquals("https://$host", normalizeServerUrl("http://$host").url)
        assertEquals("https://$host", normalizeServerUrl("https://$host/health").url)
        assertEquals("https://$host", normalizeServerUrl("https://$host:8000/").url)
        assertEquals("https://$host", normalizeServerUrl("HTTPS://$host").url)
    }

    @Test fun correctAddressIsLeftAlone() {
        val r = normalizeServerUrl("https://$host")
        assertEquals("https://$host", r.url)
        assertTrue(r.fixes.isEmpty())
        assertTrue(normalizeServerUrl("https://$host/").fixes.isEmpty())   // a trailing slash is not worth a note
    }

    @Test fun usbDevelopmentKeepsHttpAndPort() {
        assertEquals("http://127.0.0.1:8000", normalizeServerUrl("http://127.0.0.1:8000").url)
        assertTrue(normalizeServerUrl("http://127.0.0.1:8000").fixes.isEmpty())
        assertEquals("http://127.0.0.1:8000", normalizeServerUrl("127.0.0.1:8000").url)
        assertEquals("", normalizeServerUrl("  ").url)
    }
}
