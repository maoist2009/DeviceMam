// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.data.engine.parser

import com.rosan.installer.util.io.ZipEntryTimeCompat
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry

class ZipEntryTimeCompatTest {
    private lateinit var tempDirectory: File

    @BeforeTest
    fun setUp() {
        tempDirectory = Files.createTempDirectory("zip-entry-compat-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDirectory.deleteRecursively()
    }

    @Test
    fun `compat bridge handles timestamps without touching platform FileTime methods`() {
        val entry = ZipArchiveEntry("AndroidManifest.xml")
        val now = FileTime.fromMillis(1_735_000_000_000L)

        assertNull(ZipEntryTimeCompat.getLastAccessTime(entry))
        assertNull(ZipEntryTimeCompat.getCreationTime(entry))

        ZipEntryTimeCompat.setLastModifiedTime(entry, now)
        ZipEntryTimeCompat.setLastAccessTime(entry, now)
        ZipEntryTimeCompat.setCreationTime(entry, now)

        assertEquals(now, ZipEntryTimeCompat.getLastModifiedTime(entry))
        assertEquals(now, ZipEntryTimeCompat.getLastAccessTime(entry))
        assertEquals(now, ZipEntryTimeCompat.getCreationTime(entry))

        // Clearing falls back cleanly without errors
        ZipEntryTimeCompat.setLastAccessTime(entry, null)
        ZipEntryTimeCompat.setCreationTime(entry, null)
        assertNull(ZipEntryTimeCompat.getLastAccessTime(entry))
        assertNull(ZipEntryTimeCompat.getCreationTime(entry))
    }

    @Test
    fun `unified zip opens deflated data-descriptor archive through commons backend`() {
        val payload = "<?xml version=\"1.0\"?><manifest package=\"com.example.test\"/>".toByteArray()
        val archiveFile = File(tempDirectory, "data-descriptor.apk")
        // Standard ZipOutputStream writes DEFLATED entries with general purpose bit 3 (data descriptor).
        ZipOutputStream(archiveFile.outputStream()).use { output ->
            val entry = ZipEntry("AndroidManifest.xml").apply {
                method = ZipEntry.DEFLATED
                lastModifiedTime = FileTime.fromMillis(1_735_000_000_000L)
                lastAccessTime = FileTime.fromMillis(1_735_000_000_000L)
                creationTime = FileTime.fromMillis(1_735_000_000_000L)
            }
            output.putNextEntry(entry)
            output.write(payload)
            output.closeEntry()
        }

        val provider = UnifiedZipFileProvider(CommonsZipFileProvider(), SeekableZipReader())
        provider.open(archiveFile).use { archive ->
            assertEquals(UnifiedZipBackend.COMMONS_CENTRAL_DIRECTORY, archive.backend)
            val entry = requireNotNull(archive.getEntry("AndroidManifest.xml"))
            assertContentEquals(payload, archive.openEntry(entry).use { it.readBytes() })
        }
    }
}
