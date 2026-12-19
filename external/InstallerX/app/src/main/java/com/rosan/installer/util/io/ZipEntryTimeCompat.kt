// SPDX-License-Identifier: GPL-3.0-only
// WorkGuard Android 7.x (API 24/25) compatibility patch
package com.rosan.installer.util.io

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.nio.file.attribute.FileTime
import java.util.zip.ZipEntry

/**
 * Compatibility bridge for `java.util.zip.ZipEntry`'s `FileTime`-based getters and setters
 * (`getLastModifiedTime`, `getLastAccessTime`, `getCreationTime`, and their setters), which were
 * added in Android 8.0 (API 26).
 *
 * `desugar_jdk_libs_nio` backports `java.nio.file.attribute.FileTime` (`j$.nio.file.attribute.FileTime`),
 * but does not backport those API 26 `ZipEntry` methods, causing D8 to emit synthetic bridge calls
 * that fail with `NoSuchMethodError` on Android 7 (API 24/25).
 *
 * Bytecode instrumentation rewrites `ZipArchiveEntry` calls to `java.util.zip.ZipEntry` time methods
 * to invoke this helper instead.
 */
object ZipEntryTimeCompat {
    private data class ExtraTimes(
        var lastModified: FileTime? = null,
        var lastAccess: FileTime? = null,
        var creation: FileTime? = null,
    )

    private class IdentityWeakKey(
        referent: ZipEntry,
        queue: ReferenceQueue<ZipEntry>,
    ) : WeakReference<ZipEntry>(referent, queue) {
        private val identityHash = System.identityHashCode(referent)

        override fun hashCode(): Int = identityHash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is IdentityWeakKey) return false
            val self = get() ?: return false
            val target = other.get() ?: return false
            return self === target
        }
    }

    private val lock = Any()
    private val queue = ReferenceQueue<ZipEntry>()
    private val extraTimes = HashMap<IdentityWeakKey, ExtraTimes>()

    private fun drainQueueLocked() {
        while (true) {
            val stale = queue.poll() ?: break
            extraTimes.remove(stale)
        }
    }

    private fun findTimes(entry: ZipEntry): ExtraTimes? {
        synchronized(lock) {
            if (extraTimes.isEmpty()) return null
            drainQueueLocked()
            return extraTimes[IdentityWeakKey(entry, queue)]
        }
    }

    private fun getOrCreateTimes(entry: ZipEntry): ExtraTimes {
        synchronized(lock) {
            drainQueueLocked()
            val key = IdentityWeakKey(entry, queue)
            return extraTimes.getOrPut(key) { ExtraTimes() }
        }
    }

    @JvmStatic
    fun getLastModifiedTime(entry: ZipEntry): FileTime? {
        findTimes(entry)?.lastModified?.let { return it }
        // Safe to read entry.time only when setLastModifiedTime wasn't called; avoids virtual dispatch loop.
        val millis = entry.time
        return if (millis >= 0L) FileTime.fromMillis(millis) else null
    }

    @JvmStatic
    fun getLastAccessTime(entry: ZipEntry): FileTime? = findTimes(entry)?.lastAccess

    @JvmStatic
    fun getCreationTime(entry: ZipEntry): FileTime? = findTimes(entry)?.creation

    @JvmStatic
    fun setLastModifiedTime(entry: ZipEntry, time: FileTime?): ZipEntry {
        if (time == null) {
            findTimes(entry)?.lastModified = null
        } else {
            getOrCreateTimes(entry).lastModified = time
        }
        return entry
    }

    @JvmStatic
    fun setLastAccessTime(entry: ZipEntry, time: FileTime?): ZipEntry {
        if (time == null) {
            findTimes(entry)?.lastAccess = null
        } else {
            getOrCreateTimes(entry).lastAccess = time
        }
        return entry
    }

    @JvmStatic
    fun setCreationTime(entry: ZipEntry, time: FileTime?): ZipEntry {
        if (time == null) {
            findTimes(entry)?.creation = null
        } else {
            getOrCreateTimes(entry).creation = time
        }
        return entry
    }
}
