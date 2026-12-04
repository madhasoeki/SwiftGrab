package com.example.swiftgrab.service

import com.example.swiftgrab.data.prefs.DownloadPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadRequestBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `video request includes aria2c, native hls-dash override, continue, no-playlist, and mp4 merge options`() {
        val outDir = File("/tmp/swiftgrab/task1")
        val request = DownloadRequestBuilder.build(
            url = "https://example.com/video",
            outputDir = outDir,
            audioOnly = false,
            verbose = false
        )

        val commands = request.buildCommand()
        assertTrue(commands.contains("--continue"))
        assertTrue(commands.contains("--no-update"))
        assertTrue(commands.contains("--no-playlist"))
        assertTrue(commands.contains("--windows-filenames"))
        assertFalse(commands.contains("-v"))
        assertTrue(commands.contains("--downloader"))
        assertEquals(listOf("libaria2c.so", "dash,m3u8:native"), request.getArguments("--downloader"))
        assertEquals(
            "aria2c:-c -x 8 -s 8 -k 1M --file-allocation=none --summary-interval=1",
            request.getOption("--downloader-args")
        )
        assertEquals("mp4", request.getOption("--merge-output-format"))
        assertTrue(commands.contains("https://example.com/video"))
    }

    @Test
    fun `verbose flag adds -v only when explicitly enabled`() {
        val outDir = File("/tmp/swiftgrab/task_verbose")
        val request = DownloadRequestBuilder.build(
            url = "https://example.com/video",
            outputDir = outDir,
            preset = DownloadPreset.BEST_VIDEO,
            verbose = true
        )

        assertTrue(request.buildCommand().contains("-v"))
    }

    @Test
    fun `data saver preset limits resolution to 720p`() {
        val outDir = File("/tmp/swiftgrab/task3")
        val request = DownloadRequestBuilder.build(
            url = "https://example.com/video",
            outputDir = outDir,
            preset = DownloadPreset.DATA_SAVER
        )

        val formatArg = request.getOption("-f") ?: ""
        assertTrue(formatArg.contains("height<=720"))
        assertEquals("mp4", request.getOption("--merge-output-format"))
    }

    @Test
    fun `audio request includes mp3 extraction and metadata embedding`() {
        val outDir = File("/tmp/swiftgrab/task2")
        val request = DownloadRequestBuilder.build(
            url = "https://example.com/audio",
            outputDir = outDir,
            audioOnly = true
        )

        val commands = request.buildCommand()
        assertTrue(commands.contains("-x"))
        assertEquals("mp3", request.getOption("--audio-format"))
        assertTrue(commands.contains("--embed-thumbnail"))
        assertTrue(commands.contains("--embed-metadata"))
        assertTrue(commands.contains("--continue"))
    }

    @Test
    fun `request attaches --cookies flag when valid cookies file is provided`() {
        val outDir = File("/tmp/swiftgrab/task4")
        val tempCookieFile = tempFolder.newFile("x_cookies.txt").apply {
            writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t2147483647\tauth_token\tdemo\n")
        }

        val request = DownloadRequestBuilder.build(
            url = "https://x.com/user/status/123",
            outputDir = outDir,
            preset = DownloadPreset.BEST_VIDEO,
            cookiesFile = tempCookieFile
        )

        assertEquals(tempCookieFile.absolutePath, request.getOption("--cookies"))
    }

    @Test
    fun `request omits --cookies flag when cookies file is missing or empty`() {
        val outDir = File("/tmp/swiftgrab/task5")
        val emptyCookieFile = tempFolder.newFile("empty_cookies.txt")
        val missingCookieFile = File(tempFolder.root, "does_not_exist.txt")

        val emptyReq = DownloadRequestBuilder.build(
            url = "https://x.com/user/status/123",
            outputDir = outDir,
            preset = DownloadPreset.BEST_VIDEO,
            cookiesFile = emptyCookieFile
        )
        val missingReq = DownloadRequestBuilder.build(
            url = "https://x.com/user/status/123",
            outputDir = outDir,
            preset = DownloadPreset.BEST_VIDEO,
            cookiesFile = missingCookieFile
        )

        assertNull(emptyReq.getOption("--cookies"))
        assertNull(missingReq.getOption("--cookies"))
    }
}
