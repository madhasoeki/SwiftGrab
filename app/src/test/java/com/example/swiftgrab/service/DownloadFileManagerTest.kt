package com.example.swiftgrab.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class DownloadFileManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `findCompletedMediaFile rejects part, aria2, thumbnail, info json, and zero byte files`() {
        val stagingDir = tempFolder.newFolder(".staging_filter_test")

        File(stagingDir, "video.mp4.part").apply { writeText("partial-data") }
        File(stagingDir, "video.mp4.part-Frag12").apply { writeText("fragment-data") }
        File(stagingDir, "video.mp4.aria2").apply { writeText("aria2-control") }
        File(stagingDir, "thumb.webp").apply { writeText("image-bytes") }
        File(stagingDir, "thumb.jpg").apply { writeText("jpeg-bytes") }
        File(stagingDir, "meta.info.json").apply { writeText("{}") }
        File(stagingDir, "empty.mp4").apply { createNewFile() }

        assertNull(DownloadFileManager.findCompletedMediaFile(stagingDir))

        val completedVideo = File(stagingDir, "final_clip [abc].mp4").apply {
            writeText("real-video-stream")
        }
        val detected = DownloadFileManager.findCompletedMediaFile(stagingDir)
        assertNotNull(detected)
        assertEquals(completedVideo.absolutePath, detected?.absolutePath)
    }

    @Test
    fun `findCompletedMediaFile preserves completed titles containing part1 while excluding partial fragments and dotfiles`() {
        val stagingDir = tempFolder.newFolder(".staging_part1_test")

        File(stagingDir, ".task_cookies.txt").apply { writeText("# Netscape HTTP Cookie File") }
        File(stagingDir, "video.mp4.part").apply { writeText("partial") }
        File(stagingDir, "video.mp4.part1").apply { writeText("partial-seg") }
        File(stagingDir, "video.mp4.part-frag2").apply { writeText("partial-frag") }

        assertNull(DownloadFileManager.findCompletedMediaFile(stagingDir))

        val legitimateEpisode = File(stagingDir, "clip.part1 [id123].mp4").apply {
            writeText("completed-episode-bytes")
        }
        val detected = DownloadFileManager.findCompletedMediaFile(stagingDir)
        assertNotNull(detected)
        assertEquals(legitimateEpisode.absolutePath, detected?.absolutePath)
    }

    @Test
    fun `findCompletedMediaFile prefers media extension over larger sidecar file`() {
        val stagingDir = tempFolder.newFolder(".staging_media_pref")

        File(stagingDir, "large_notes.txt").apply {
            writeText("x".repeat(500))
        }
        val audioFile = File(stagingDir, "podcast_episode.m4a").apply {
            writeText("audio-data")
        }

        val detected = DownloadFileManager.findCompletedMediaFile(stagingDir)
        assertNotNull(detected)
        assertEquals(audioFile.absolutePath, detected?.absolutePath)
    }

    @Test
    fun `safeStagingDir rejects path traversal and invalid taskIds`() {
        val baseDir = tempFolder.newFolder("staging_base")
        val invalidIds = listOf("", "   ", "../escape", "foo/bar", "foo\\bar", "..")
        for (invalidId in invalidIds) {
            try {
                DownloadFileManager.safeStagingDir(baseDir, invalidId)
                fail("Expected IllegalArgumentException for taskId='$invalidId'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        val safe = DownloadFileManager.safeStagingDir(baseDir, "valid-task-uuid-1")
        assertEquals(File(baseDir, ".staging_valid-task-uuid-1").canonicalPath, safe.canonicalPath)
    }

    @Test
    fun `reserveUniqueTargetFile creates distinct files when target name already exists`() {
        val targetDir = tempFolder.newFolder("reserve_unique")
        File(targetDir, "video.mp4").writeText("existing")

        val reserved1 = DownloadFileManager.reserveUniqueTargetFile(targetDir, "video.mp4") { 999L }
        assertNotNull(reserved1)
        assertEquals("video_999.mp4", reserved1.name)
        assertTrue(reserved1.exists())

        val reserved2 = DownloadFileManager.reserveUniqueTargetFile(targetDir, "video.mp4") { 999L }
        assertNotNull(reserved2)
        assertEquals("video_999_1.mp4", reserved2.name)
    }

    @Test
    fun `resolveDownloadDir uses custom path when valid and falls back to default`() {
        val defaultPublicDir = tempFolder.newFolder("PublicDownloads", "SwiftGrab")
        val customFolder = tempFolder.newFolder("CustomFolder")

        val resolvedCustom = DownloadFileManager.resolveDownloadDir(
            customPath = customFolder.absolutePath,
            defaultPublicDir = defaultPublicDir
        )
        assertEquals(customFolder.absolutePath, resolvedCustom.absolutePath)

        val resolvedDefault = DownloadFileManager.resolveDownloadDir(
            customPath = null,
            defaultPublicDir = defaultPublicDir
        )
        assertEquals(defaultPublicDir.absolutePath, resolvedDefault.absolutePath)

        val resolvedBlank = DownloadFileManager.resolveDownloadDir(
            customPath = "   ",
            defaultPublicDir = defaultPublicDir
        )
        assertEquals(defaultPublicDir.absolutePath, resolvedBlank.absolutePath)
    }

    @Test
    fun `buildUniqueTargetFile preserves non-existing file name and appends timestamp on conflict`() {
        val targetDir = tempFolder.newFolder("target_dir")
        val newFile = DownloadFileManager.buildUniqueTargetFile(targetDir, "video.mp4", 99999L)
        assertEquals("video.mp4", newFile.name)

        // Simulate conflict
        File(targetDir, "video.mp4").writeText("exists")
        val conflicted = DownloadFileManager.buildUniqueTargetFile(targetDir, "video.mp4", 99999L)
        assertEquals("video_99999.mp4", conflicted.name)

        // Simulate second conflict with same timestamp
        File(targetDir, "video_99999.mp4").writeText("exists-2")
        val doubleConflicted = DownloadFileManager.buildUniqueTargetFile(targetDir, "video.mp4", 99999L)
        assertEquals("video_99999_1.mp4", doubleConflicted.name)

        // Conflict without extension
        File(targetDir, "audiofile").writeText("audio")
        val conflictedNoExt = DownloadFileManager.buildUniqueTargetFile(targetDir, "audiofile", 88888L)
        assertEquals("audiofile_88888", conflictedNoExt.name)
    }

    @Test
    fun `findCompletedMediaFile ignores intermediate download files`() {
        val staging = tempFolder.newFolder("staging_test")
        File(staging, "track.mp3.part").writeText("part")
        File(staging, "track.mp3.aria2").writeText("aria2")
        File(staging, "track.mp3.ytdl").writeText("ytdl")
        File(staging, "track.mp3.temp").writeText("temp")

        val foundBefore = DownloadFileManager.findCompletedMediaFile(staging)
        assertEquals(null, foundBefore)

        val completeMedia = File(staging, "track.mp3").apply { writeText("audio-data") }
        val foundAfter = DownloadFileManager.findCompletedMediaFile(staging)
        assertNotNull(foundAfter)
        assertEquals(completeMedia.absolutePath, foundAfter?.absolutePath)
    }

    @Test
    fun `reserveUniqueTargetFile atomically reserves unique target paths without overwriting`() {
        val targetDir = tempFolder.newFolder("atomic_reserve")

        val first = DownloadFileManager.reserveUniqueTargetFile(targetDir, "clip.mp4") { 12345L }
        val second = DownloadFileManager.reserveUniqueTargetFile(targetDir, "clip.mp4") { 12345L }
        val third = DownloadFileManager.reserveUniqueTargetFile(targetDir, "clip.mp4") { 12345L }

        assertEquals("clip.mp4", first.name)
        assertEquals("clip_12345.mp4", second.name)
        assertEquals("clip_12345_1.mp4", third.name)
        assertTrue(first.exists())
        assertTrue(second.exists())
        assertTrue(third.exists())
    }

    @Test
    fun `reserveUniqueTargetFile is thread safe under concurrent exports`() {
        val targetDir = tempFolder.newFolder("concurrent_reserve")
        val threadCount = 8
        val executor = Executors.newFixedThreadPool(threadCount)
        try {
            val tasks = (1..threadCount).map {
                Callable {
                    DownloadFileManager.reserveUniqueTargetFile(
                        targetDir = targetDir,
                        fileName = "same.mp4",
                        timestampProvider = { 555L }
                    )
                }
            }
            val reserved = executor.invokeAll(tasks).map { it.get().absolutePath }.toSet()
            assertEquals(threadCount, reserved.size)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `safeStagingDir rejects path traversal`() {
        val baseDir = tempFolder.newFolder("staging_base")
        DownloadFileManager.safeStagingDir(baseDir, "../outside")
    }

    @Test
    fun `isPathWithinAllowedRoots enforces FileProvider root boundaries`() {
        val roots = listOf(
            "/storage/emulated/0/Download",
            "/storage/emulated/0/Android/data/com.example.swiftgrab/files/Download",
            "/data/user/0/com.example.swiftgrab/files/downloads"
        )

        assertTrue(
            DownloadFileManager.isPathWithinAllowedRoots(
                "/storage/emulated/0/Download/SwiftGrab/video.mp4",
                roots
            )
        )
        assertFalse(
            DownloadFileManager.isPathWithinAllowedRoots(
                "/storage/emulated/0/DownloadBackup/video.mp4",
                roots
            )
        )
        assertFalse(
            DownloadFileManager.isPathWithinAllowedRoots(
                "/storage/9876-5432/Movies/video.mp4",
                roots
            )
        )
        assertFalse(
            DownloadFileManager.isPathWithinAllowedRoots(
                "/storage/emulated/0/Movies/video.mp4",
                roots
            )
        )
    }

    @Test
    fun `isPathWithinAllowedRoots handles Windows backslashes and mixed separators`() {
        val windowsRoots = listOf(
            "C:\\Users\\Public\\Downloads",
            "D:/external/media"
        )

        assertTrue(
            DownloadFileManager.isPathWithinAllowedRoots(
                "C:\\Users\\Public\\Downloads\\video.mp4",
                windowsRoots
            )
        )
        assertTrue(
            DownloadFileManager.isPathWithinAllowedRoots(
                "C:/Users/Public/Downloads/sub/video.mp4",
                windowsRoots
            )
        )
        assertTrue(
            DownloadFileManager.isPathWithinAllowedRoots(
                "D:\\external\\media\\video.mp4",
                windowsRoots
            )
        )
        assertFalse(
            DownloadFileManager.isPathWithinAllowedRoots(
                "C:\\Users\\Public\\DownloadsBackup\\video.mp4",
                windowsRoots
            )
        )
        assertFalse(
            DownloadFileManager.isPathWithinAllowedRoots(
                "C:\\Windows\\System32\\calc.exe",
                windowsRoots
            )
        )
    }
}
