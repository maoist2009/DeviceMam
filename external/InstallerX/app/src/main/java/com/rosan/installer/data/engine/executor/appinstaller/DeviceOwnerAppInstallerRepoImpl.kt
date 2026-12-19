// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.data.engine.executor.appinstaller

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.VersionedPackage
import android.os.Build
import android.os.Process
import com.rosan.installer.core.reflection.ReflectionProvider
import com.rosan.installer.data.engine.executor.PackageManagerUtil
import com.rosan.installer.domain.engine.model.install.InstallEntity
import com.rosan.installer.domain.engine.model.install.InstallMetadata
import com.rosan.installer.domain.engine.model.install.InstallPhase
import com.rosan.installer.domain.engine.model.install.InstallWriteProgress
import com.rosan.installer.domain.engine.model.install.shouldAutoDeleteSource
import com.rosan.installer.domain.engine.model.install.sourcePath
import com.rosan.installer.domain.engine.repository.AppInstallerRepository
import com.rosan.installer.domain.privileged.model.PostInstallTaskInfo
import com.rosan.installer.domain.privileged.provider.PostInstallTaskProvider
import com.rosan.installer.domain.settings.model.config.Authorizer
import com.rosan.installer.domain.settings.model.config.ConfigModel
import com.workguard.orgpolicy.OrgBridgeRegistry
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import timber.log.Timber

/**
 * Drives InstallerX installations through OwnDroid's active Device Owner PackageInstaller bridge,
 * bypassing OEM unknown-source / sideload prompts without requiring Shizuku or an external Dhizuku app.
 */
class DeviceOwnerAppInstallerRepoImpl(
    private val context: Context,
    private val reflect: ReflectionProvider,
    private val postInstallTaskProvider: PostInstallTaskProvider,
) : AppInstallerRepository {
    private val taskScope = CoroutineScope(Dispatchers.IO)

    override suspend fun resolveInstallerPackageName(config: ConfigModel): String = context.packageName

    @SuppressLint("RequestInstallPackagesPolicy")
    override suspend fun doInstallWork(
        config: ConfigModel,
        entities: List<InstallEntity>,
        metadata: InstallMetadata,
        respectPlatformInstallPolicy: Boolean,
        blacklist: List<String>,
        sharedUserIdBlacklist: List<String>,
        sharedUserIdExemption: List<String>,
        onProgress: suspend (InstallWriteProgress) -> Unit,
        onPhaseChanged: suspend (InstallPhase) -> Unit,
    ) {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: throw IllegalStateException("Device Owner bridge is not registered")

        onPhaseChanged(InstallPhase.WRITING)
        val totalBytes = InstallProgressWriter.totalBytesOrNull(entities.map { it.data.getSize() })
        var aggregateBytes = 0L
        var lastReportedBytes = -1L
        if (totalBytes != null) {
            onProgress(InstallWriteProgress(0L, totalBytes))
        }

        val result = runCatching {
            entities.groupBy { it.packageName }.forEach { (packageName, pkgEntities) ->
                val pkgTotalBytes = pkgEntities.sumOf { it.data.getSize().coerceAtLeast(0L) }
                val isSplitOrUpdate = pkgEntities.size > 1
                val sessionId = bridge.openDeviceOwnerInstallSession(
                    context = context,
                    packageNameHint = packageName,
                    totalSizeBytes = pkgTotalBytes,
                    isSplitOrUpdate = isSplitOrUpdate,
                ).getOrThrow()

                metadata.onPlatformSessionActiveChanged(sessionId, true)
                try {
                    for (entity in pkgEntities) {
                        bridge.writeSessionEntry(sessionId, entity.name) {
                            val raw = entity.data.getInstallInputStreamWhileNotEmpty()
                                ?: throw IOException("Failed to open input stream for ${entity.name}")
                            if (totalBytes == null) {
                                raw
                            } else {
                                ProgressInputStream(raw) { delta ->
                                    aggregateBytes += delta
                                    if (aggregateBytes - lastReportedBytes >= PROGRESS_STEP_BYTES || aggregateBytes >= totalBytes) {
                                        lastReportedBytes = aggregateBytes
                                        runBlocking {
                                            onProgress(InstallWriteProgress(aggregateBytes.coerceAtMost(totalBytes), totalBytes))
                                        }
                                    }
                                }
                            }
                        }.getOrThrow()
                    }
                    if (totalBytes != null && lastReportedBytes < totalBytes) {
                        onProgress(InstallWriteProgress(totalBytes, totalBytes))
                    }

                    onPhaseChanged(InstallPhase.INSTALLING)
                    val receiver = LocalIntentReceiver(reflect)
                    bridge.commitInstallSession(context, sessionId, receiver.getIntentSender()).getOrThrow()
                    PackageManagerUtil.installResultVerify(context, receiver)
                } catch (e: Exception) {
                    bridge.abandonInstallSession(sessionId)
                    throw e
                } finally {
                    metadata.onPlatformSessionActiveChanged(sessionId, false)
                }
            }
        }

        if (result.isSuccess) {
            val packageName = entities.firstOrNull()?.packageName
            val shouldDelete = config.shouldAutoDeleteSource(entities.firstOrNull()?.sourceType)
            val pathsToDelete = if (shouldDelete) entities.sourcePath().toList() else emptyList()
            if (packageName != null && shouldDelete && pathsToDelete.isNotEmpty()) {
                taskScope.launch {
                    runCatching {
                        postInstallTaskProvider.executeTasks(
                            authorizer = Authorizer.None,
                            customizeAuthorizer = config.customizeAuthorizer,
                            info = PostInstallTaskInfo(
                                packageName = packageName,
                                enableDexopt = false,
                                dexoptMode = config.dexoptMode.value,
                                forceDexopt = false,
                                enableAutoDelete = true,
                                deletePaths = pathsToDelete,
                            ),
                        )
                    }.onFailure { Timber.e(it, "Post-install source cleanup failed") }
                }
            }
        }

        result.onFailure { throw it }
    }

    override suspend fun getUninstallPackageInfo(config: ConfigModel, packageName: String, userId: Int, flags: Long): PackageInfo {
        validateUninstallUser(Process.myUid() / 100000, userId)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, flags.toInt())
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun doUninstallWork(config: ConfigModel, packageName: String, userId: Int) {
        validateUninstallUser(Process.myUid() / 100000, userId)
        val packageInstaller = context.packageManager.packageInstaller
        val receiver = LocalIntentReceiver(reflect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && config.uninstallFlags != 0) {
            packageInstaller.uninstall(
                VersionedPackage(packageName, PackageManager.VERSION_CODE_HIGHEST),
                config.uninstallFlags,
                receiver.getIntentSender(),
            )
        } else {
            packageInstaller.uninstall(packageName, receiver.getIntentSender())
        }
        PackageManagerUtil.uninstallResultVerify(context, receiver)
    }

    override suspend fun approveSession(config: ConfigModel, sessionId: Int, granted: Boolean) {
        val installer = context.packageManager.packageInstaller
        runCatching {
            val method = installer::class.java.getMethod(
                "setPermissionsResult",
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
            method.invoke(installer, sessionId, granted)
        }.getOrElse {
            if (!granted) {
                runCatching { installer.abandonSession(sessionId) }
            }
        }
    }

    private class ProgressInputStream(
        input: InputStream,
        private val onDelta: (Long) -> Unit,
    ) : FilterInputStream(input) {
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) onDelta(1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) onDelta(count.toLong())
            return count
        }
    }

    private companion object {
        const val PROGRESS_STEP_BYTES = 128 * 1024L
    }
}
