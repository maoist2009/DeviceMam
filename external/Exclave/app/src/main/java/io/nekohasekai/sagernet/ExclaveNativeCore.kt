package io.nekohasekai.sagernet

import android.util.Log

/**
 * Safe loader and availability probe for Exclave's Go JNI library (`libgojni.so`).
 * Prevents UnsatisfiedLinkError crash loops on startup when native binaries are absent.
 */
object ExclaveNativeCore {
    private const val TAG = "ExclaveNativeCore"

    @Volatile
    private var probed = false

    @Volatile
    private var available = false

    @Volatile
    var loadError: Throwable? = null
        private set

    val isAvailable: Boolean
        get() {
            ensureLoaded()
            return available
        }

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (probed) return available
        probed = true
        return try {
            System.loadLibrary("gojni")
            available = true
            loadError = null
            true
        } catch (t: Throwable) {
            available = false
            loadError = t
            Log.w(TAG, "libgojni.so is not available in this build: ${t.message}")
            false
        }
    }

    fun requireAvailable() {
        if (!isAvailable) {
            throw IllegalStateException(
                "Exclave Go native core (libgojni.so) is not bundled in this build",
                loadError
            )
        }
    }
}
