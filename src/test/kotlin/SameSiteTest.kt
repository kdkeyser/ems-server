package io.konektis

import kotlin.test.*

class SameSiteTest {
    @Test fun `same host and port, with or without the default port`() {
        assertTrue(isSameSite("http://192.168.1.5:8080", "192.168.1.5:8080"))
        assertTrue(isSameSite("http://NAS.local", "nas.local:80"))
        assertTrue(isSameSite("https://nas.local", "nas.local:443"))
        assertTrue(isSameSite("http://[::1]:8080", "[::1]:8080"))
    }

    @Test fun `anything else is another site`() {
        assertFalse(isSameSite("http://192.168.1.5:3000", "192.168.1.5:8080"))
        assertFalse(isSameSite("http://192.168.1.5", "192.168.1.5:8080"))
        assertFalse(isSameSite("null", "192.168.1.5:8080"))
        assertFalse(isSameSite("", ""))
        assertFalse(isSameSite("http://nas.local", null))
    }
}
