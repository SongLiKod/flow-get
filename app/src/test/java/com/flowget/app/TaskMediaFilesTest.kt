package com.flowget.app

import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.task.TaskMediaFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TaskMediaFilesTest {
    @Test fun mediaFilesInDir_filtersAndSortsEpisodes() {
        val dir = File.createTempFile("flowget_media_", "")
        dir.delete(); dir.mkdirs()
        try {
            File(dir, "E02.mkv").writeBytes(ByteArray(10))
            File(dir, "E01.mp4").writeBytes(ByteArray(10))
            File(dir, "cover.jpg").writeBytes(ByteArray(10))
            File(dir, "readme.txt").writeText("x")
            val media = TaskMediaFiles.mediaFilesInDir(dir)
            assertEquals(listOf("E01.mp4", "E02.mkv"), media.map { it.name })
        } finally { dir.deleteRecursively() }
    }

    @Test fun archiveAndMediaNameDetection() {
        assertTrue(TaskMediaFiles.isArchiveName("show.zip"))
        assertTrue(TaskMediaFiles.isArchiveName("show.rar"))
        assertTrue(TaskMediaFiles.isArchiveName("show.7z"))
        assertTrue(TaskMediaFiles.isArchiveName("show.zip.001"))
        assertTrue(TaskMediaFiles.isArchiveName("show.z01"))
        assertFalse(TaskMediaFiles.isArchiveName("show.mp4"))
        assertTrue(TaskMediaFiles.isMediaFile(File("episode.MP4")))
        assertTrue(TaskMediaFiles.isMediaFile(File("episode.mkv")))
        assertFalse(TaskMediaFiles.isMediaFile(File("cover.jpg")))
    }

    @Test fun archiveExtraction_listsAllEpisodesAndReusesMarker() = runBlocking {
        val base = File.createTempFile("flowget_archive_", "")
        base.delete(); base.mkdirs()
        val zip = File(base, "series.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            listOf("E01.mp4", "sub/E02.mp4", "readme.txt").forEach { name ->
                out.putNextEntry(ZipEntry(name))
                out.write(ByteArray(16))
                out.closeEntry()
            }
        }
        try {
            val res = TaskMediaFiles.ensureArchiveExtracted(zip)
            assertTrue(res is FlowResult.Success)
            val dest = (res as FlowResult.Success).data
            assertEquals("series_files", dest.name)
            val media = TaskMediaFiles.mediaFilesInDir(dest)
            assertEquals(listOf("E01.mp4", "E02.mp4"), media.map { it.name })
            assertTrue(File(dest, ".flowget_extracted").exists())
            val again = TaskMediaFiles.ensureArchiveExtracted(zip)
            assertTrue(again is FlowResult.Success)
            assertEquals(dest.absolutePath, (again as FlowResult.Success).data.absolutePath)
        } finally { base.deleteRecursively() }
    }
}
