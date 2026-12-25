package com.flowget.app

import com.flowget.app.core.file.FileExporter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class FileExporterTest {
    @Test fun uniqueName_appendsSequenceWithoutBreakingExtension() {
        val existing = mutableSetOf<String>()
        assertEquals("movie.mp4", FileExporter.uniqueName("movie.mp4", { it in existing }))
        existing.add("movie.mp4")
        assertEquals("movie (1).mp4", FileExporter.uniqueName("movie.mp4", { it in existing }))
        existing.add("movie (1).mp4")
        assertEquals("movie (2).mp4", FileExporter.uniqueName("movie.mp4", { it in existing }))
    }

    @Test fun uniqueName_keepsDirectoryNameIntact() {
        val existing = setOf("backup.2026")
        assertEquals("backup.2026 (1)", FileExporter.uniqueName("backup.2026", { it in existing }, isDirectory = true))
    }

    @Test fun totalBytes_coversDirectoryRecursively() {
        val dir = File.createTempFile("flowget_export_", "")
        dir.delete()
        dir.mkdirs()
        try {
            val sub = File(dir, "sub").apply { mkdirs() }
            File(dir, "a.txt").writeBytes(ByteArray(100))
            File(sub, "b.txt").writeBytes(ByteArray(250))
            assertEquals(350L, FileExporter.totalBytes(dir))
        } finally { dir.deleteRecursively() }
    }
}
