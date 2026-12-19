// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.data.session.resolver

import com.rosan.installer.R
import com.rosan.installer.data.engine.parser.CommonsZipException
import com.rosan.installer.data.session.util.transferChannelWithProgress
import com.rosan.installer.domain.engine.exception.SeekableZipException
import com.rosan.installer.domain.session.model.ProgressEntity
import com.rosan.installer.util.io.ZIP_FALLBACK_CHARSET_COMPAT
import com.rosan.installer.util.resolveThrowableStringRes
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipError
import java.util.zip.ZipException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest

class AndroidPrePieZipCompatTest {
    private lateinit var tempDirectory: File

    @BeforeTest
    fun setUp() {
        tempDirectory = Files.createTempDirectory("pre-pie-zip-compat").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDirectory.deleteRecursively()
    }

    @Test
    fun `cache suffix and effective source path recover extension when proc path is a virtual pipe`() {
        assertEquals(".apk", resolveCacheSuffix("pipe:[4242]", "app-release.apk"))
        assertEquals("app-release.apk", resolveEffectiveSourcePath("pipe:[4242]", "app-release.apk"))
        assertEquals(".apks", resolveCacheSuffix("/dev/fuse/123", "bundle.APKS"))
        assertEquals(".xapk", resolveCacheSuffix("/storage/emulated/0/Download/game.xapk", null))
        assertEquals(".cache", resolveCacheSuffix("pipe:[4242]", "no_extension"))
    }

    @Test
    fun `transferChannelWithProgress throws when channel stalls before totalSize instead of leaving truncated file`() = runTest {
        val source = File(tempDirectory, "short.apk").apply {
            writeBytes("PK\u0003\u0004short".toByteArray())
        }
        val dest = File(tempDirectory, "dest.apk")
        val progress = MutableSharedFlow<ProgressEntity>(extraBufferCapacity = 16)

        FileInputStream(source).channel.use { src ->
            assertFailsWith<IOException> {
                transferChannelWithProgress(
                    sourceChannel = src,
                    sourceOffset = 0L,
                    destFile = dest,
                    totalSize = source.length() + 1024L,
                    progressFlow = progress,
                    uptimeMillis = { 1000L },
                )
            }
        }
    }

    @Test
    fun `transferChannelWithProgress copies exact bounded slice`() = runTest {
        val prefix = "HEADER_".toByteArray()
        val payload = "PK\u0003\u0004BODY".toByteArray()
        val suffix = "_TRAILER".toByteArray()
        val source = File(tempDirectory, "sliced.apk").apply {
            writeBytes(prefix + payload + suffix)
        }
        val dest = File(tempDirectory, "sliced_out.apk")
        val progress = MutableSharedFlow<ProgressEntity>(extraBufferCapacity = 16)

        FileInputStream(source).channel.use { src ->
            transferChannelWithProgress(
                sourceChannel = src,
                sourceOffset = prefix.size.toLong(),
                destFile = dest,
                totalSize = payload.size.toLong(),
                progressFlow = progress,
                uptimeMillis = { 1000L },
            )
        }

        assertContentEquals(payload, dest.readBytes())
    }

    @Test
    fun `zip fallback charset and zip error mapping handle all zip failure types`() {
        assertNotNull(ZIP_FALLBACK_CHARSET_COMPAT)
        assertEquals(R.string.exception_zip_exception, resolveThrowableStringRes(ZipException("bad")))
        assertEquals(R.string.exception_zip_exception, resolveThrowableStringRes(ZipError("zip error")))
        assertEquals(R.string.exception_zip_exception, resolveThrowableStringRes(CommonsZipException("commons")))
        assertEquals(R.string.exception_zip_exception, resolveThrowableStringRes(SeekableZipException("seekable")))
    }
}
