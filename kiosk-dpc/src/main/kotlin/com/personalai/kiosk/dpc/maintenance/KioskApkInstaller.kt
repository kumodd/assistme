package com.personalai.kiosk.dpc.maintenance

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.personalai.kiosk.dpc.KioskDpcApp
import com.personalai.kiosk.dpc.device.KioskDeviceCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure JVM URL & checksum validator for administrator-configured Sunbo Vault APK links.
 */
object ApkUrlValidator {
    private val blockedHosts = setOf("127.0.0.1", "localhost", "::1", "[::1]", "0.0.0.0")

    fun validateHttpsUrl(rawUrl: String): Result<URL> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "APK download URL cannot be empty." }
        val parsed = URL(trimmed)
        require(parsed.protocol.equals("https", ignoreCase = true)) {
            "Only HTTPS URLs are allowed (got '${parsed.protocol}')."
        }
        val host = parsed.host.lowercase(Locale.US)
        require(host.isNotBlank() && host !in blockedHosts) {
            "Loopback/local host URLs are not permitted ($host)."
        }
        val path = parsed.path.orEmpty().lowercase(Locale.US)
        require(!(host.contains("drive.google.com") && (path.startsWith("/file/") || path.endsWith("/view")))) {
            "Google Drive sharing pages return HTML, not raw APK bytes. Use a direct HTTPS release asset URL (e.g. GitHub Release)."
        }
        parsed
    }

    fun normalizeOptionalSha256(raw: String?): Result<String?> = runCatching {
        val cleaned = raw?.trim()?.lowercase(Locale.US).orEmpty()
        if (cleaned.isEmpty()) return@runCatching null
        require(cleaned.length == 64 && cleaned.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Optional SHA-256 must be exactly 64 hex characters."
        }
        cleaned
    }
}

/**
 * Pure JVM allowlist ensuring the DPC installer only installs or updates Sunbo Android Vault.
 */
object ApkPackageAllowlist {
    val SUNBO_PACKAGES: Set<String> = setOf(
        KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE,
        KioskDeviceCapabilities.SUNBO_DEBUG_PACKAGE
    )

    fun isAllowed(packageName: String?): Boolean =
        packageName != null && packageName in SUNBO_PACKAGES
}

sealed interface ApkInstallState {
    data object Idle : ApkInstallState
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : ApkInstallState
    data object Verifying : ApkInstallState
    data object Installing : ApkInstallState
    data class Succeeded(val packageName: String, val sha256: String) : ApkInstallState
    data class Failed(val message: String) : ApkInstallState
}

/**
 * Downloads, verifies (HTTPS-only, non-HTML, optional SHA-256, package allowlist), and silently
 * installs or updates Sunbo Android Vault using Android's Device Owner [PackageInstaller] API.
 * In-place updates preserve Sunbo's SQLCipher DB, Keystore keys, audio, and BLE pairing credentials.
 */
class KioskApkInstaller(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    @Volatile
    private var pendingSha256: String = ""
    @Volatile
    private var pendingPackageName: String = ""

    private val prefs by lazy {
        // Stores only non-secret HTTPS URL and optional expected SHA-256 checksum.
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow<ApkInstallState>(ApkInstallState.Idle)
    val state: StateFlow<ApkInstallState> = _state.asStateFlow()

    fun getConfiguredUrl(): String =
        prefs.getString(KEY_APK_URL, DEFAULT_SUNBO_APK_URL) ?: DEFAULT_SUNBO_APK_URL

    fun getConfiguredSha256(): String =
        prefs.getString(KEY_APK_SHA256, "").orEmpty()

    fun saveConfig(url: String, optionalSha256: String): Result<Unit> {
        ApkUrlValidator.validateHttpsUrl(url).onFailure { return Result.failure(it) }
        val normalizedSha = ApkUrlValidator.normalizeOptionalSha256(optionalSha256)
            .getOrElse { return Result.failure(it) }
        prefs.edit()
            .putString(KEY_APK_URL, url.trim())
            .putString(KEY_APK_SHA256, normalizedSha.orEmpty())
            .apply()
        return Result.success(Unit)
    }

    /**
     * Reads optional initial install link metadata passed inside QR `PROVISIONING_ADMIN_EXTRAS_BUNDLE`.
     */
    fun applyProvisioningExtras(extras: PersistableBundle?) {
        if (extras == null) return
        val url = extras.getString(EXTRA_KEY_SUNBO_APK_URL)?.trim().orEmpty()
        val sha = extras.getString(EXTRA_KEY_SUNBO_APK_SHA256)?.trim().orEmpty()
        if (url.isNotEmpty() && ApkUrlValidator.validateHttpsUrl(url).isSuccess) {
            val normalizedSha = ApkUrlValidator.normalizeOptionalSha256(sha).getOrNull().orEmpty()
            prefs.edit()
                .putString(KEY_APK_URL, url)
                .putString(KEY_APK_SHA256, normalizedSha)
                .apply()
        }
    }

    fun startDownloadAndInstall(
        urlOverride: String? = null,
        expectedSha256Override: String? = null
    ) {
        if (activeJob?.isActive == true) return
        val app = context.applicationContext as? KioskDpcApp
        if (app != null && !app.policyManager.isDeviceOwner()) {
            _state.value = ApkInstallState.Failed("Device Owner is required for silent APK installation.")
            return
        }

        val targetUrl = (urlOverride ?: getConfiguredUrl()).trim()
        val targetShaRaw = expectedSha256Override ?: getConfiguredSha256()

        activeJob = scope.launch {
            val tempApk = File(context.cacheDir, TEMP_APK_NAME)
            try {
                val validatedUrl = ApkUrlValidator.validateHttpsUrl(targetUrl).getOrThrow()
                val expectedSha = ApkUrlValidator.normalizeOptionalSha256(targetShaRaw).getOrThrow()

                saveConfig(targetUrl, expectedSha.orEmpty())
                app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_START", "host=${validatedUrl.host}")

                _state.value = ApkInstallState.Downloading(0L, -1L)
                val computedSha = downloadHttpsFollowingRedirects(validatedUrl, tempApk)

                _state.value = ApkInstallState.Verifying
                if (expectedSha != null && !computedSha.equals(expectedSha, ignoreCase = true)) {
                    throw SecurityException("SHA-256 mismatch: expected ${expectedSha.take(12)}…, got ${computedSha.take(12)}…")
                }

                val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageArchiveInfo(
                        tempApk.absolutePath,
                        PackageManager.PackageInfoFlags.of(0L)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageArchiveInfo(tempApk.absolutePath, 0)
                } ?: throw IllegalArgumentException("Downloaded file is not a valid Android APK.")

                val archivePkg = archiveInfo.packageName
                if (!ApkPackageAllowlist.isAllowed(archivePkg)) {
                    throw SecurityException(
                        "Rejected APK package '$archivePkg'. Allowed: ${ApkPackageAllowlist.SUNBO_PACKAGES.joinToString()}."
                    )
                }

                pendingSha256 = computedSha
                pendingPackageName = archivePkg
                _state.value = ApkInstallState.Installing
                commitSilentInstall(tempApk, archivePkg)
            } catch (t: Throwable) {
                Log.w(TAG, "Sunbo APK install/update failed: ${t.message}")
                app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_FAIL", t.message.orEmpty().take(120))
                _state.value = ApkInstallState.Failed(t.message ?: "APK installation failed.")
            } finally {
                if (tempApk.exists()) tempApk.delete()
            }
        }
    }

    internal fun onInstallCallbackResult(status: Int, message: String?, packageName: String?) {
        val app = context.applicationContext as? KioskDpcApp
        val resolvedPkg = packageName?.takeIf { it.isNotBlank() } ?: pendingPackageName
        if (status == PackageInstaller.STATUS_SUCCESS) {
            app?.recoveryManager?.resetAfterAdminIntervention()
            if (resolvedPkg.isNotBlank()) {
                app?.policyManager?.provisionRuntimePermissions(resolvedPkg)
                if (app?.policyManager?.isMaintenanceMode() == false) {
                    app.policyManager.applyProductionKioskPolicies(
                        sunboPackage = resolvedPkg,
                        pinConfigured = app.adminManager.isPinConfigured()
                    )
                }
            }
            app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_OK", "pkg=$resolvedPkg")
            _state.value = ApkInstallState.Succeeded(
                packageName = resolvedPkg.ifBlank { KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE },
                sha256 = pendingSha256
            )
        } else {
            val errMsg = message?.takeIf { it.isNotBlank() } ?: "PackageInstaller status=$status"
            app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_FAIL", errMsg)
            _state.value = ApkInstallState.Failed(errMsg)
        }
    }

    private fun downloadHttpsFollowingRedirects(startUrl: URL, destFile: File): String {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS) {
            val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect ($code) missing Location header.")
                    val nextUrl = URL(currentUrl, location)
                    currentUrl = ApkUrlValidator.validateHttpsUrl(nextUrl.toString()).getOrThrow()
                    return@repeat
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Server returned HTTP $code for APK download.")
                }
                val contentType = conn.contentType.orEmpty().lowercase(Locale.US)
                if (contentType.contains("text/html")) {
                    throw IllegalStateException(
                        "Server returned an HTML page instead of an APK file (check direct download URL)."
                    )
                }
                val totalBytes = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var bytesRead = 0L
                var lastEmitBytes = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            bytesRead += n
                            if (bytesRead - lastEmitBytes >= 256 * 1024L || (totalBytes > 0 && bytesRead == totalBytes)) {
                                lastEmitBytes = bytesRead
                                _state.value = ApkInstallState.Downloading(bytesRead, totalBytes)
                            }
                        }
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects while downloading APK.")
    }

    private fun commitSilentInstall(apkFile: File, expectedPackage: String) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(expectedPackage)
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            FileInputStream(apkFile).use { input ->
                session.openWrite("sunbo_vault_base.apk", 0L, apkFile.length()).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    session.fsync(output)
                }
            }
            val callbackIntent = Intent(context, KioskInstallResultReceiver::class.java).apply {
                action = ACTION_INSTALL_RESULT
            }
            val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, piFlags)
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            runCatching { session.abandon() }
            throw t
        } finally {
            session.close()
        }
    }

    companion object {
        private const val TAG = "KioskApkInstaller"
        private const val PREFS_NAME = "kiosk_apk_installer_prefs"
        private const val KEY_APK_URL = "sunbo_apk_url"
        private const val KEY_APK_SHA256 = "sunbo_apk_sha256"
        private const val TEMP_APK_NAME = "sunbo_vault_pending.apk"
        private const val MAX_REDIRECTS = 6

        const val ACTION_INSTALL_RESULT = "com.personalai.kiosk.dpc.ACTION_SUNBO_INSTALL_RESULT"
        const val EXTRA_KEY_SUNBO_APK_URL = "sunbo_apk_url"
        const val EXTRA_KEY_SUNBO_APK_SHA256 = "sunbo_apk_sha256"

        const val DEFAULT_SUNBO_APK_URL =
            "https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-debug.apk"
    }
}

class KioskInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != KioskApkInstaller.ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val pkgName = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
        val app = context.applicationContext as? KioskDpcApp ?: return
        app.apkInstaller.onInstallCallbackResult(status, message, pkgName)
    }
}
