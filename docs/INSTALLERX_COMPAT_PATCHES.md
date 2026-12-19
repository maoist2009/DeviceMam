# InstallerX Android 6.0+ (API 23+) Compatibility Patches

To keep upstream InstallerX rebases low-conflict and auditable, all Android 6.0 / 7.x compatibility patches are isolated into small compat helpers and minimal single-line API-level guards.

## 1. Gradle & Core Library Desugaring
- `/gradle/libs.versions.toml`: switched `android-desugar` from `desugar_jdk_libs` to `com.android.tools:desugar_jdk_libs_nio:2.1.5` so `java.nio.channels.SeekableByteChannel`, `java.nio.ByteBuffer`, and `java.time.*` (`InstallStateUiMapper`) are supported cleanly on API 23+.
- `/external/InstallerX/app/build.gradle.kts`: enabled `isCoreLibraryDesugaringEnabled = true` and added `coreLibraryDesugaring(libs.android.desugar)` (while `:installerx-app` keeps `minSdk = 23`).

## 2. FileChannel / NIO Patch (Fixes Android 7 `NoSuchMethodError: java.io.File.toPath()`)
- **New isolated helper**: `com.rosan.installer.util.io.FileChannelCompat.kt` -> `openReadOnlyFileChannel(file: File): SeekableByteChannel = FileInputStream(file).channel` (API 1, no `File.toPath()` or `StandardOpenOption`).
- **Call sites** (2 lines total):
  - `data/engine/parser/CommonsZipFileProvider.kt`: `openReadOnlyFileChannel(file)`
  - `domain/engine/model/source/DataEntity.kt`: `openReadOnlyFileChannel(File(path))`

## 3. PackageManager & Settings Compat Helpers
- **Isolated in**: `com.rosan.installer.util.pm.PackageManagerUtil.kt`
  - `PackageManager.canRequestPackageInstallsCompat()` — returns `true` on `< Build.VERSION_CODES.O` (global Unknown Sources toggle instead of per-app permission).
  - `PackageManager.getPackageUidCompat(packageName)` — uses `PackageInfoFlags` on API 33+, `getPackageUid(pkg, 0)` on API 24–32, and `getApplicationInfo(pkg, 0).uid` on API 23.
  - `buildUnknownSourceSettingsIntent(packageName)` — uses `ACTION_MANAGE_UNKNOWN_APP_SOURCES` on API 26+, falling back to `Settings.ACTION_SECURITY_SETTINGS` on API 23–25.
- **API 24+ / 26+ Call-site Guards**:
  - `InstalledAppInfoProviderImpl.kt`: guards `applicationInfo?.minSdkVersion` (`>= N`).
  - `SessionParamsExt.kt`: guards `setInstallReason(...)` (`>= O`).
  - `NoneAppInstallerRepoImpl.kt` & `InstallerActivity.kt`: uses `canRequestPackageInstallsCompat()` & `buildUnknownSourceSettingsIntent(...)`.
  - `UnknownSourcePermissionChecker.kt`: returns `true` on `< O` (since `AppOpsManager.permissionToOp(REQUEST_INSTALL_PACKAGES)` is null on API 23–25), uses `canRequestPackageInstallsCompat()` and `getPackageUidCompat()`.
  - `PlatformInstallPolicyChecker.kt`, `ConfigResolver.kt`, `GetResolvedConfigUseCase.kt`, `SessionNotifierImpl.kt`: use `getPackageUidCompat()`.
  - `ErrorSuggestionUtils.kt`: uses `buildUnknownSourceSettingsIntent(...)`.

## 4. Android < 9 (`SDK_INT < 28`) Content URI Cache & ZIP Resilience Patches
On Android 7–8 (`Build.VERSION.SDK_INT < Build.VERSION_CODES.P`), `SourceResolver.resolveDescriptorRange` returns `null`, forcing all `content://` package picks through `SourceResolver.cacheStream` -> `IOUtil.transferWithProgress` and native `AssetManager.addAssetPath`.
- **`util/io/FileChannelCompat.kt`**: added `ZIP_FALLBACK_CHARSET_COMPAT` (`Cp437` with safe fallback to `ISO_8859_1`), shared by `CommonsZipFileProvider.kt`, `DataEntity.kt`, and `SeekableZipReader.kt` so ROMs missing `Cp437` in ICU do not crash on ZIP init.
- **`data/session/util/IOUtil.kt`**: `transferWithProgress` now duplicates `sourceFd` (`ParcelFileDescriptor.dup`), verifies `OsConstants.S_ISREG` before opening a `FileChannel`, and throws on stalled/incomplete `transferTo` (`transferred <= 0L` or `position != totalSize`) instead of closing the caller's `AssetFileDescriptor` or silently creating a 0-byte/truncated `.cache` file.
- **`data/session/resolver/SourceResolver.kt`**: `cacheStream` preserves archive suffixes (`.apk`, `.apks`, `.apkm`, `.xapk`, `.zip`, `.dm`) via `OpenableColumns.DISPLAY_NAME`, ignores virtual `/proc` paths (`pipe:`, `socket:`, `anon_inode:`, `/dev/`), validates `tempFile.length() == knownLength`, falls back cleanly to `afd.createInputStream()` / `ContentResolver.openInputStream(uri)`, and rejects 0-byte cached files before analysis.

## 5. Android < 9 `AssetManager.addAssetPath` & `ZipError` Patches
- **`data/engine/parser/ApkParser.kt`**: `< P` branch closes leaked `AssetManager` on failure/`cookie == 0`, uses `openXmlResourceParser(cookie, "AndroidManifest.xml")`, and falls back to `parseManifestBytes` (`XmlBlock`) when `archive` already provides `AndroidManifest.xml` (e.g., if Android 7 `libziparchive`/`ZipFileRO` emits `zip error` / `cookie == 0`).
- **`data/engine/parser/FileTypeDetector.kt`**, **`data/engine/repository/AnalyserRepositoryImpl.kt`**, **`util/ThrowableUtil.kt`**: explicitly catch `java.util.zip.ZipError` (`Error` subclass) and map `ZipError`, `CommonsZipException`, and `SeekableZipException` to `R.string.exception_zip_exception`.
- **Android 7 (`minSdk = 24` / API < 26) `ZipArchiveEntry` `FileTime` Crash Fix**:
  - `commons-compress:1.28.0`'s `ZipArchiveEntry` extends `java.util.zip.ZipEntry` and calls `ZipEntry`'s API 26+ `FileTime` methods (`getLastAccessTime`, `getCreationTime`, `getLastModifiedTime`, and their setters). `desugar_jdk_libs_nio` backports `FileTime`, not these `ZipEntry` methods, causing D8 to emit `$$ExternalSyntheticAPIConversion` calls that throw `NoSuchMethodError` on Android 7 (especially visible when `SeekableZipReader` declines `DATA_DESCRIPTOR_FLAG` entries and falls back cleanly on `CommonsZipFileProvider`).
  - Added `util/io/ZipEntryTimeCompat.kt` (identity-weak-keyed `ExtraTimes` store + API 1 `ZipEntry.time`) and `CommonsCompressZipEntryCompatFactory` (`AsmClassVisitorFactory` in `/app/build.gradle.kts`) so all `ZipEntry` `FileTime` calls in `ZipArchiveEntry` are rewritten to `ZipEntryTimeCompat` prior to D8/R8 desugaring.

## 6. Enterprise Policy Anti-Downgrade & Anti-Replay Safeguards
Implemented in `com.example.policy.ServerlessClient.kt` and `CryptoEngine.kt`:
- **Root-of-Trust Public Key Pinning**: Once an organization policy is active, all subsequent updates (via clipboard Armored TXT or Serverless `/get/all`) are locked to the established administrator public key, blocking rogue admin replacement attempts.
- **Strict Monotonic Version Anti-Downgrade**: Any incoming policy with `newPolicy.version <= activePolicy.version` is strictly rejected with an explicit downgrade attack alert.
- **Strict Timestamp Monotonicity**: Any policy with `newPolicy.issuedAt <= activePolicy.issuedAt` is rejected as a timestamp rollback attack, with future clock-skew bounded within 24 hours.
- **Payload Digest Anti-Replay**: The cryptographic SHA-256 digest of the canonical JSON payload is tracked and persisted, immediately blocking exact payload replay submissions.
- **Clean Reset on Authorized Downer Exit**: When `DownerCleaner.executeCleanExit` releases Device Owner, all persisted anti-replay and version markers are cleared, allowing fresh enrollment.


