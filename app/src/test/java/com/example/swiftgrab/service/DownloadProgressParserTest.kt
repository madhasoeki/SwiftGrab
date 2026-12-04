package com.example.swiftgrab.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadProgressParserTest {

    @Test
    fun `parses ytdlp standard download line accurately`() {
        val line = "[download]  45.2% of  120.00MiB at    8.40MiB/s ETA 00:09"
        val parsed = DownloadProgressParser.parse(
            callbackProgress = 45.2f,
            callbackEtaSeconds = 9L,
            rawLine = line
        )

        assertEquals(45.2f, parsed.progress, 0.01f)
        assertEquals("8.40 MB/s", parsed.speed)
        assertEquals("00:09", parsed.eta)
        assertEquals(120L * 1024L * 1024L, parsed.totalBytes)
        assertTrue(parsed.downloadedBytes > 0L)
    }

    @Test
    fun `parses aria2c progress line accurately`() {
        val line = "[#1a2b3c 54MiB/120MiB(45%) CN:8 DL:8.4MiB ETA:1m20s]"
        val parsed = DownloadProgressParser.parse(
            callbackProgress = 45.0f,
            callbackEtaSeconds = -1L,
            rawLine = line
        )

        assertEquals(45.0f, parsed.progress, 0.01f)
        assertEquals("8.4 MB/s", parsed.speed)
        assertEquals("01:20", parsed.eta)
        assertEquals(54L * 1024L * 1024L, parsed.downloadedBytes)
        assertEquals(120L * 1024L * 1024L, parsed.totalBytes)
    }

    @Test
    fun `parses ytdlp line with tilde approximate size`() {
        val line = "[download]  50.0% of ~100.00MiB at   10.50MiB/s ETA 00:05"
        val parsed = DownloadProgressParser.parse(
            callbackProgress = 50.0f,
            callbackEtaSeconds = 5L,
            rawLine = line
        )

        assertEquals(50.0f, parsed.progress, 0.01f)
        assertEquals("10.50 MB/s", parsed.speed)
        assertEquals("00:05", parsed.eta)
        assertEquals(100L * 1024L * 1024L, parsed.totalBytes)
        assertEquals(50L * 1024L * 1024L, parsed.downloadedBytes)
    }

    @Test
    fun `formats eta above one hour correctly`() {
        val eta = DownloadProgressParser.formatEta(3665L, "")
        assertEquals("01:01:05", eta)
    }

    @Test
    fun `formats aria2c eta with hours minutes and seconds correctly`() {
        val eta = DownloadProgressParser.formatEta(-1L, "[#1a2b3c 54MiB/120MiB(45%) CN:8 DL:8.4MiB ETA:1h5m20s]")
        assertEquals("01:05:20", eta)
    }

    @Test
    fun `formats aria2c eta with hours and minutes correctly`() {
        val eta = DownloadProgressParser.formatEta(-1L, "ETA:2h10m")
        assertEquals("02:10:00", eta)
    }

    @Test
    fun `formats aria2c eta with seconds only correctly`() {
        val eta = DownloadProgressParser.formatEta(-1L, "ETA:45s")
        assertEquals("00:45", eta)
    }

    @Test
    fun `returns empty string for empty aria2c eta`() {
        val eta = DownloadProgressParser.formatEta(-1L, "ETA:")
        assertEquals("", eta)
    }

    @Test
    fun `preserves lastKnownProgress on non-progress log lines`() {
        val mergerLine = "[Merger] Merging formats into \"output.mp4\""
        val debugLine = "[debug] Command-line config: ['-v']"
        val destinationLine = "[download] Destination: 100% Best of 500MB.mp4"

        for (line in listOf(mergerLine, debugLine, destinationLine)) {
            val parsed = DownloadProgressParser.parse(
                callbackProgress = -1f,
                callbackEtaSeconds = -1L,
                rawLine = line,
                lastKnownTotalBytes = 500_000L,
                lastKnownDownloadedBytes = 495_000L,
                lastKnownProgress = 99.0f
            )
            assertEquals("Line $line should preserve progress", 99.0f, parsed.progress, 0.01f)
            assertEquals("Line $line should preserve totalBytes", 500_000L, parsed.totalBytes)
            assertEquals("Line $line should preserve downloadedBytes", 495_000L, parsed.downloadedBytes)
        }
    }

    @Test
    fun `throttler limits updates to minimum 250ms interval`() {
        var fakeTime = 1000L
        val throttler = UpdateThrottler(minIntervalMs = 250L) { fakeTime }

        assertTrue(throttler.shouldUpdate())

        fakeTime = 1100L
        assertFalse(throttler.shouldUpdate())

        fakeTime = 1249L
        assertFalse(throttler.shouldUpdate())

        fakeTime = 1250L
        assertTrue(throttler.shouldUpdate())

        fakeTime = 1260L
        assertFalse(throttler.shouldUpdate())
        assertTrue(throttler.shouldUpdate(force = true))
    }

    @Test
    fun `parse prioritizes recognized line percent over zero callbackProgress`() {
        val line = "[download]  42.5% of  100.00MiB at    5.00MiB/s ETA 00:11"
        val parsed = DownloadProgressParser.parse(
            callbackProgress = 0f,
            callbackEtaSeconds = 11L,
            rawLine = line
        )

        assertEquals(42.5f, parsed.progress, 0.01f)
        assertEquals(42L * 1024L * 1024L + 512L * 1024L, parsed.downloadedBytes)
    }

    @Test
    fun `parse retains lastKnownDownloadedBytes without recomputing when no new progress arrives`() {
        val parsed = DownloadProgressParser.parse(
            callbackProgress = -1f,
            callbackEtaSeconds = -1L,
            rawLine = "[Merger] Merging formats into \"final.mp4\"",
            lastKnownTotalBytes = 1_000_000L,
            lastKnownDownloadedBytes = 950_000L,
            lastKnownProgress = 80.0f
        )

        assertEquals(80.0f, parsed.progress, 0.01f)
        assertEquals(950_000L, parsed.downloadedBytes)
    }
}
