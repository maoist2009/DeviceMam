// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 InstallerX Revived contributors
package com.rosan.installer.data.session.util

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.rosan.installer.domain.session.model.ProgressEntity
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Buffer optimized for modern Android filesystem block sizes
private const val COPY_BUFFER_SIZE = 1 * 1024 * 1024 // 1MB

// Balance between sendfile() syscall efficiency and UI responsiveness
private const val CHUNK_SIZE = 16 * 1024 * 1024L // 16MB

/**
 * Copies data from InputStream to OutputStream with progress reporting.
 *
 * @param output Target output stream
 * @param totalSize Total expected bytes (-1 if unknown)
 * @param progressFlow Flow to emit progress updates
 */
suspend fun InputStream.copyToWithProgress(
    output: OutputStream,
    totalSize: Long,
    progressFlow: MutableSharedFlow<ProgressEntity>,
) = withContext(Dispatchers.IO) {
    // Switch to IO dispatcher to prevent thread starvation
    var bytesCopied = 0L
    val buf = ByteArray(COPY_BUFFER_SIZE)
    val step = if (totalSize > 0) (totalSize * 0.01f).toLong().coerceAtLeast(128 * 1024) else Long.MAX_VALUE
    var nextEmit = step
    var lastEmitTime = 0L

    if (totalSize > 0) progressFlow.emit(ProgressEntity.InstallPreparing(0f))

    var read = this@copyToWithProgress.read(buf)
    while (read >= 0) {
        if (!currentCoroutineContext().isActive) throw CancellationException()
        output.write(buf, 0, read)
        bytesCopied += read

        val now = SystemClock.uptimeMillis()
        if (totalSize > 0 && bytesCopied >= nextEmit && now - lastEmitTime >= 200) {
            progressFlow.tryEmit(ProgressEntity.InstallPreparing(bytesCopied.toFloat() / totalSize))
            lastEmitTime = now
            nextEmit = (bytesCopied / step + 1) * step
        }
        read = this@copyToWithProgress.read(buf)
    }
    if (totalSize > 0) progressFlow.emit(ProgressEntity.InstallPreparing(1f))
}

/**
 * Transfers data using NIO FileChannel (Zero-Copy / Kernel-Space copy).
 * Duplicates [sourceFd] and verifies regular-file semantics so a failed NIO probe on
 * Android 6–8 content providers never closes or corrupts the caller's [FileDescriptor].
 */
suspend fun transferWithProgress(
    sourceFd: FileDescriptor,
    sourceOffset: Long,
    destFile: File,
    totalSize: Long,
    progressFlow: MutableSharedFlow<ProgressEntity>,
) = withContext(Dispatchers.IO) {
    if (sourceOffset < 0L) throw IOException("Negative source offset: $sourceOffset")
    if (totalSize <= 0L) throw IOException("Invalid NIO transfer size: $totalSize")

    val duplicated = ParcelFileDescriptor.dup(sourceFd)
    val autoCloseInput = try {
        val st = Os.fstat(duplicated.fileDescriptor)
        if (st.st_mode != 0 && !OsConstants.S_ISREG(st.st_mode)) {
            throw IOException("Source descriptor is not a regular file")
        }
        if (st.st_size > 0L && (sourceOffset > st.st_size || totalSize > st.st_size - sourceOffset)) {
            throw IOException("Source range exceeds underlying file size: offset=$sourceOffset, size=$totalSize, st_size=${st.st_size}")
        }
        ParcelFileDescriptor.AutoCloseInputStream(duplicated)
    } catch (error: ErrnoException) {
        runCatching { duplicated.close() }
        throw IOException("Failed to stat source file descriptor: ${error.message}", error)
    } catch (error: Throwable) {
        runCatching { duplicated.close() }
        throw error
    }

    autoCloseInput.use { input ->
        transferChannelWithProgress(
            sourceChannel = input.channel,
            sourceOffset = sourceOffset,
            destFile = destFile,
            totalSize = totalSize,
            progressFlow = progressFlow,
        )
    }
}

internal suspend fun transferChannelWithProgress(
    sourceChannel: FileChannel,
    sourceOffset: Long,
    destFile: File,
    totalSize: Long,
    progressFlow: MutableSharedFlow<ProgressEntity>,
    uptimeMillis: () -> Long = SystemClock::uptimeMillis,
) = withContext(Dispatchers.IO) {
    if (sourceOffset < 0L) throw IOException("Negative source offset: $sourceOffset")
    if (totalSize <= 0L) throw IOException("Invalid NIO transfer size: $totalSize")

    FileOutputStream(destFile).channel.use { dst ->
        var position = 0L
        val chunkSize = CHUNK_SIZE
        var nextEmit = chunkSize / 2
        var lastEmitTime = 0L

        progressFlow.emit(ProgressEntity.InstallPreparing(0f))

        while (position < totalSize) {
            if (!currentCoroutineContext().isActive) throw CancellationException()

            val count = (totalSize - position).coerceAtMost(chunkSize)
            val transferred = sourceChannel.transferTo(sourceOffset + position, count, dst)

            if (transferred <= 0L) {
                throw IOException("NIO transfer stalled at $position/$totalSize bytes")
            }

            position += transferred

            val now = uptimeMillis()
            if (position >= nextEmit && now - lastEmitTime >= 200) {
                progressFlow.tryEmit(ProgressEntity.InstallPreparing(position.toFloat() / totalSize))
                lastEmitTime = now
                nextEmit = position + (chunkSize / 2)
            }
        }

        if (position != totalSize) {
            throw IOException("Incomplete NIO transfer: expected=$totalSize, actual=$position")
        }
        progressFlow.emit(ProgressEntity.InstallPreparing(1f))
    }
}
