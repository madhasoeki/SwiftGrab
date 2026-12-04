package com.example.swiftgrab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorSecurityTest {

    @Test
    fun `rejects IPv6 loopback, ULA, link-local, multicast, IPv4-mapped, and NAT64 hosts`() {
        val blockedIpv6 = listOf(
            "https://[::1]/video.mp4",
            "https://[0:0:0:0:0:0:0:1]/video.mp4",
            "https://[fc00::1]/secret",
            "https://[fd12:3456:789a::1]/secret",
            "https://[fe80::1%25eth0]/local",
            "https://[ff02::1]/multicast",
            "https://[::ffff:127.0.0.1]/mapped",
            "https://[::ffff:192.168.1.10]/mapped-lan",
            "https://[64:ff9b::10.0.0.1]/nat64",
            "https://2001:4860:4860::8888/watch",
            "https://[2001:4860:0:0:0:0:8.8.8.8::]/watch",
            "https://[2001:4860:4860::+1]/watch"
        )
        blockedIpv6.forEach { url ->
            assertFalse("Expected blocked IPv6 URL: $url", UrlValidator.isValidWebUrl(url))
            assertNull("Expected null extractUrl for: $url", UrlValidator.extractUrl(url))
        }
    }

    @Test
    fun `rejects shorthand, octal, hex, CGNAT IPv4, trailing dot localhost, whitespace, and dangerous schemes`() {
        val blocked = listOf(
            "http://127.1/secret",
            "http://0177.0.0.1/secret",
            "http://127.0.0.08/secret",
            "http://0x7f.0.0.1/secret",
            "http://2130706433/secret",
            "https://100.64.0.1/cgnat",
            "https://localhost./admin",
            "https://WWW.LOCALHOST./admin",
            "intent://scan/#Intent;scheme=http;end",
            "blob:https://youtube.com/1234",
            "vbscript:msgbox(1)"
        )
        blocked.forEach { url ->
            assertFalse("Expected blocked URL: $url", UrlValidator.isValidWebUrl(url))
            assertNull("Expected null extractUrl for: $url", UrlValidator.extractUrl(url))
        }

        assertFalse(UrlValidator.isValidWebUrl("https://youtube.com/watch?v=1\nHost: evil"))
        assertFalse(UrlValidator.isValidWebUrl("https://youtube.com/watch?v=1\u0000evil"))

        assertTrue(UrlValidator.isValidWebUrl("https://[2001:4860:4860::8888]/watch?v=1"))
        assertTrue(UrlValidator.isValidWebUrl("https://WWW.YouTube.com/watch?v=abc"))
        assertTrue(UrlValidator.isValidWebUrl("https://media.example/video.mp4?label=blob:clip"))
        assertEquals(
            "https://www.youtube.com/watch?v=abc",
            UrlValidator.extractUrl("See metadata:https://www.youtube.com/watch?v=abc")
        )
    }
}
