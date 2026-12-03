package com.example.swiftgrab.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.swiftgrab.data.cookies.CookieStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CookieStorageSecurityTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        CookieStorageManager.clearXCookies(context)
    }

    @Test
    fun `parseToNetscape strips CRLF, tab, and null-byte cookie injection payloads`() {
        val injected = "auth_token=good123\r\n.evil.com\tTRUE\t/\tTRUE\t0\tbad\tval; ct0=safe\u0000bad"
        val parsed = CookieStorageManager.parseToNetscape(injected)
        assertEquals("", parsed)

        val mixed = "auth_token=clean_token_value; bad_tab=abc\tdef; twid=u%3D12345"
        val mixedParsed = CookieStorageManager.parseToNetscape(mixed)
        assertTrue(mixedParsed.contains("auth_token\tclean_token_value"))
        assertTrue(mixedParsed.contains("twid\tu%3D12345"))
        assertFalse(mixedParsed.contains("bad_tab"))
    }

    @Test
    fun `parseToNetscape returns empty string when no valid key=value pairs exist`() {
        assertEquals("", CookieStorageManager.parseToNetscape("   ; ; invalid_without_equals "))
        assertFalse(CookieStorageManager.saveXCookies(context, "invalid_without_equals"))
        assertFalse(CookieStorageManager.hasValidXCookies(context))
    }

    @Test
    fun `isXDomain rejects non-http schemes and userinfo spoofing`() {
        assertTrue(CookieStorageManager.isXDomain("https://x.com/user/status/123"))
        assertTrue(CookieStorageManager.isXDomain("https://mobile.twitter.com/i/status/1"))
        assertFalse(CookieStorageManager.isXDomain("javascript://x.com/%0aalert(1)"))
        assertFalse(CookieStorageManager.isXDomain("file://x.com/cookies.txt"))
        assertFalse(CookieStorageManager.isXDomain("https://x.com@evil.example/status/1"))
    }

    @Test
    fun `clearXCookies removes abandoned temporary cookie file alongside final file`() {
        val cookiesDir = java.io.File(context.filesDir, "cookies").apply { mkdirs() }
        val tmpFile = java.io.File(cookiesDir, "x_cookies.txt.tmp").apply {
            writeText("stale-temp-cookie-payload")
        }
        assertTrue(tmpFile.exists())

        CookieStorageManager.clearXCookies(context)
        assertFalse(tmpFile.exists())
        assertFalse(CookieStorageManager.hasValidXCookies(context))
    }
}
