// SPDX-License-Identifier: GPL-3.0-only
// WorkGuard Android 6.0+ (API 23+) compatibility patch
package com.rosan.installer.util.io

import java.io.File
import java.io.FileInputStream
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Opens a read-only [SeekableByteChannel] without calling [File.toPath] or referencing
 * `java.nio.file.StandardOpenOption`, both of which require Android 8.0 (API 26) at runtime.
 * [FileInputStream.getChannel] returns a [java.nio.channels.FileChannel] since API 1.
 */
internal fun openReadOnlyFileChannel(file: File): SeekableByteChannel = FileInputStream(file).channel

/**
 * Resolves the CP437 charset required by the ZIP specification, falling back to ISO-8859-1 on
 * stripped-down Android 6/7 ICU tables that throw [java.nio.charset.UnsupportedCharsetException].
 */
internal val ZIP_FALLBACK_CHARSET_COMPAT: Charset by lazy {
    runCatching { Charset.forName("Cp437") }
        .getOrDefault(StandardCharsets.ISO_8859_1)
}
