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
import com.personalai.kiosk.dpc.BuildConfig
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

enum class ApkInstallTarget(val displayName: String) {
    SUNBO_VAULT("Sunbo Vault"),
    KIOSK_DPC("Kiosk DPC")
}

/**
 * Pure JVM URL & checksum validator for administrator-configured direct APK links.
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
 * Pure JVM allowlist ensuring the DPC installer only installs or updates allowed packages.
 */
object ApkPackageAllowlist {
    val SUNBO_PACKAGES: Set<String> = setOf(
        KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE,
        KioskDeviceCapabilities.SUNBO_DEBUG_PACKAGE
    )
    val DPC_PACKAGES: Set<String> = setOf("com.personalai.kiosk.dpc")

    fun allowedFor(target: ApkInstallTarget): Set<String> = when (target) {
        ApkInstallTarget.SUNBO_VAULT -> SUNBO_PACKAGES
        ApkInstallTarget.KIOSK_DPC -> DPC_PACKAGES
    }

    fun isAllowed(
        packageName: String?,
        target: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT
    ): Boolean = packageName != null && packageName in allowedFor(target)
}

sealed interface ApkInstallState {
    data object Idle : ApkInstallState
    data class Downloading(val target: ApkInstallTarget, val bytesRead: Long, val totalBytes: Long) : ApkInstallState
    data class Verifying(val target: ApkInstallTarget) : ApkInstallState
    data class Installing(val target: ApkInstallTarget) : ApkInstallState
    data class Succeeded(val target: ApkInstallTarget, val packageName: String, val sha256: String) : ApkInstallState
    data class Failed(val target: ApkInstallTarget, val message: String) : ApkInstallState
}

/**
 * Downloads, verifies (HTTPS-only, non-HTML, optional SHA-256, package allowlist), and silently
 * installs or updates either Sunbo Android Vault or Kiosk DPC using Device Owner [PackageInstaller].
 */
class KioskApkInstaller(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    @Volatile
    private var pendingTarget: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT
    @Volatile
    private var pendingSha256: String = ""
    @Volatile
    private var pendingPackageName: String = ""

    private val prefs by lazy {
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow<ApkInstallState>(ApkInstallState.Idle)
    val state: StateFlow<ApkInstallState> = _state.asStateFlow()

    fun getConfiguredUrl(target: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT): String = when (target) {
        ApkInstallTarget.SUNBO_VAULT -> prefs.getString(KEY_APK_URL, DEFAULT_SUNBO_APK_URL) ?: DEFAULT_SUNBO_APK_URL
        ApkInstallTarget.KIOSK_DPC -> prefs.getString(KEY_DPC_APK_URL, DEFAULT_DPC_APK_URL) ?: DEFAULT_DPC_APK_URL
    }

    fun getConfiguredSha256(target: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT): String = when (target) {
        ApkInstallTarget.SUNBO_VAULT -> prefs.getString(KEY_APK_SHA256, "").orEmpty()
        ApkInstallTarget.KIOSK_DPC -> prefs.getString(KEY_DPC_APK_SHA256, "").orEmpty()
    }

    fun saveConfig(
        url: String,
        optionalSha256: String,
        target: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT
    ): Result<Unit> {
        ApkUrlValidator.validateHttpsUrl(url).onFailure { return Result.failure(it) }
        val normalizedSha = ApkUrlValidator.normalizeOptionalSha256(optionalSha256)
            .getOrElse { return Result.failure(it) }
        val (urlKey, shaKey) = keysFor(target)
        prefs.edit()
            .putString(urlKey, url.trim())
            .putString(shaKey, normalizedSha.orEmpty())
            .apply()
        return Result.success(Unit)
    }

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
        val dpcUrl = extras.getString(EXTRA_KEY_DPC_APK_URL)?.trim().orEmpty()
        val dpcSha = extras.getString(EXTRA_KEY_DPC_APK_SHA256)?.trim().orEmpty()
        if (dpcUrl.isNotEmpty() && ApkUrlValidator.validateHttpsUrl(dpcUrl).isSuccess) {
            val normalizedSha = ApkUrlValidator.normalizeOptionalSha256(dpcSha).getOrNull().orEmpty()
            prefs.edit()
                .putString(KEY_DPC_APK_URL, dpcUrl)
                .putString(KEY_DPC_APK_SHA256, normalizedSha)
                .apply()
        }
    }

    fun startDownloadAndInstall(
        urlOverride: String? = null,
        expectedSha256Override: String? = null,
        target: ApkInstallTarget = ApkInstallTarget.SUNBO_VAULT
    ) {
        if (activeJob?.isActive == true) return
        val app = context.applicationContext as? KioskDpcApp
        if (app != null && !app.policyManager.isDeviceOwner()) {
            _state.value = ApkInstallState.Failed(target, "Device Owner is required for silent APK installation.")
            return
        }

        val targetUrl = (urlOverride ?: getConfiguredUrl(target)).trim()
        val targetShaRaw = expectedSha256Override ?: getConfiguredSha256(target)

        activeJob = scope.launch {
            val tempApk = File(context.cacheDir, if (target == ApkInstallTarget.KIOSK_DPC) TEMP_DPC_APK_NAME else TEMP_APK_NAME)
            try {
                val validatedUrl = ApkUrlValidator.validateHttpsUrl(targetUrl).getOrThrow()
                val expectedSha = ApkUrlValidator.normalizeOptionalSha256(targetShaRaw).getOrThrow()

                saveConfig(targetUrl, expectedSha.orEmpty(), target)
                app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_START", "target=${target.name} host=${validatedUrl.host}")

                _state.value = ApkInstallState.Downloading(target, 0L, -1L)
                val computedSha = downloadHttpsFollowingRedirects(target, validatedUrl, tempApk)

                _state.value = ApkInstallState.Verifying(target)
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
                if (!ApkPackageAllowlist.isAllowed(archivePkg, target)) {
                    throw SecurityException(
                        "Rejected APK package '$archivePkg' for ${target.displayName}. Allowed: ${ApkPackageAllowlist.allowedFor(target).joinToString()}."
                    )
                }

                pendingTarget = target
                pendingSha256 = computedSha
                pendingPackageName = archivePkg
                _state.value = ApkInstallState.Installing(target)
                commitSilentInstall(tempApk, archivePkg, target)
            } catch (t: Throwable) {
                Log.w(TAG, "${target.displayName} APK install/update failed: ${t.message}")
                app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_FAIL", "target=${target.name} ${t.message.orEmpty().take(100)}")
                _state.value = ApkInstallState.Failed(target, t.message ?: "APK installation failed.")
            } finally {
                if (tempApk.exists()) tempApk.delete()
            }
        }
    }

    internal fun onInstallCallbackResult(status: Int, message: String?, packageName: String?) {
        val app = context.applicationContext as? KioskDpcApp
        val target = pendingTarget
        val resolvedPkg = packageName?.takeIf { it.isNotBlank() } ?: pendingPackageName
        if (status == PackageInstaller.STATUS_SUCCESS) {
            if (target == ApkInstallTarget.SUNBO_VAULT) {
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
            }
            app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_OK", "target=${target.name} pkg=$resolvedPkg")
            _state.value = ApkInstallState.Succeeded(
                target = target,
                packageName = resolvedPkg.ifBlank {
                    if (target == ApkInstallTarget.KIOSK_DPC) "com.personalai.kiosk.dpc"
                    else KioskDeviceCapabilities.SUNBO_RELEASE_PACKAGE
                },
                sha256 = pendingSha256
            )
        } else {
            val errMsg = message?.takeIf { it.isNotBlank() } ?: "PackageInstaller status=$status"
            app?.diagnosticsManager?.recordSafeEvent("APK_INSTALL_FAIL", "target=${target.name} $errMsg")
            _state.value = ApkInstallState.Failed(target, errMsg)
        }
    }

    private fun keysFor(target: ApkInstallTarget): Pair<String, String> = when (target) {
        ApkInstallTarget.SUNBO_VAULT -> KEY_APK_URL to KEY_APK_SHA256
        ApkInstallTarget.KIOSK_DPC -> KEY_DPC_APK_URL to KEY_DPC_APK_SHA256
    }

    private fun downloadHttpsFollowingRedirects(
        target: ApkInstallTarget,
        startUrl: URL,
        destFile: File
    ): String {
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
                                _state.value = ApkInstallState.Downloading(target, bytesRead, totalBytes)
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

    private fun commitSilentInstall(apkFile: File, expectedPackage: String, target: ApkInstallTarget) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(expectedPackage)
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            val splitName = if (target == ApkInstallTarget.KIOSK_DPC) "kiosk_dpc_base.apk" else "sunbo_vault_base.apk"
            FileInputStream(apkFile).use { input ->
                session.openWrite(splitName, 0L, apkFile.length()).use { output ->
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
        private const val KEY_DPC_APK_URL = "kiosk_dpc_apk_url"
        private const val KEY_DPC_APK_SHA256 = "kiosk_dpc_apk_sha256"
        private const val TEMP_APK_NAME = "sunbo_vault_pending.apk"
        private const val TEMP_DPC_APK_NAME = "kiosk_dpc_pending.apk"
        private const val MAX_REDIRECTS = 6

        const val ACTION_INSTALL_RESULT = "com.personalai.kiosk.dpc.ACTION_SUNBO_INSTALL_RESULT"
        const val EXTRA_KEY_SUNBO_APK_URL = "sunbo_apk_url"
        const val EXTRA_KEY_SUNBO_APK_SHA256 = "sunbo_apk_sha256"
        const val EXTRA_KEY_DPC_APK_URL = "kiosk_dpc_apk_url"
        const val EXTRA_KEY_DPC_APK_SHA256 = "kiosk_dpc_apk_sha256"

        val DEFAULT_SUNBO_APK_URL: String
            get() = if (BuildConfig.DEBUG) {
                "https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-debug.apk"
            } else {
                "https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-release.apk"
            }
        val DEFAULT_DPC_APK_URL: String
            get() = if (BuildConfig.DEBUG) {
                "https://github.com/kumodd/assistme/releases/download/kiosk-dpc-v1.0.0-debug/kiosk-dpc-debug.apk"
            } else {
                "https://github.com/kumodd/assistme/releases/download/kiosk-dpc-v1.0.0-release/kiosk-dpc-release.apk"
            }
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
