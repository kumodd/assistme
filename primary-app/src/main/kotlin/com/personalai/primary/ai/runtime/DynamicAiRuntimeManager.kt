package com.personalai.primary.ai.runtime

import android.app.Activity
import android.content.Context
import android.content.IntentSender
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.splitcompat.SplitCompat
import com.google.android.play.core.splitinstall.SplitInstallException
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallManagerFactory
import com.google.android.play.core.splitinstall.SplitInstallRequest
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import com.google.android.play.core.splitinstall.model.SplitInstallErrorCode
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AiRuntimeInstallState {
    data object Checking : AiRuntimeInstallState
    data class NotInstalled(
        val approxSizeMb: Int = 26,
        val note: String? = null
    ) : AiRuntimeInstallState

    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val statusLabel: String
    ) : AiRuntimeInstallState

    data class RequiresConfirmation(
        val sessionId: Int,
        internal val sessionState: SplitInstallSessionState
    ) : AiRuntimeInstallState

    data object Installed : AiRuntimeInstallState

    data class Failed(
        val errorCode: Int,
        val message: String
    ) : AiRuntimeInstallState
}

/**
 * Coordinates Play Feature Delivery (`:ai_runtime`) on-demand download and [SplitCompat]
 * activation so the base install stays < 10 MB while full local LLM/ASR/ONNX/Diarization
 * remains one tap away.
 */
@Singleton
class DynamicAiRuntimeManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bridge: DynamicAiRuntimeBridge,
    private val deviceTierManager: DeviceTierManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val splitInstallManager: SplitInstallManager by lazy {
        SplitInstallManagerFactory.create(context)
    }

    private val _state = MutableStateFlow<AiRuntimeInstallState>(AiRuntimeInstallState.Checking)
    val state: StateFlow<AiRuntimeInstallState> = _state.asStateFlow()

    @Volatile
    private var activeSessionId: Int = 0

    private val stateListener = SplitInstallStateUpdatedListener { sessionState ->
        if (DynamicAiRuntimeBridge.MODULE_NAME !in sessionState.moduleNames()) return@SplitInstallStateUpdatedListener
        activeSessionId = sessionState.sessionId()
        when (sessionState.status()) {
            SplitInstallSessionStatus.PENDING -> {
                _state.value = AiRuntimeInstallState.Downloading(
                    bytesDownloaded = 0L,
                    totalBytes = sessionState.totalBytesToDownload().coerceAtLeast(DEFAULT_BYTES_ESTIMATE),
                    statusLabel = "Queued on Google Play..."
                )
            }
            SplitInstallSessionStatus.DOWNLOADING -> {
                _state.value = AiRuntimeInstallState.Downloading(
                    bytesDownloaded = sessionState.bytesDownloaded(),
                    totalBytes = sessionState.totalBytesToDownload().coerceAtLeast(DEFAULT_BYTES_ESTIMATE),
                    statusLabel = "Downloading Local AI Engine..."
                )
            }
            SplitInstallSessionStatus.DOWNLOADED -> {
                _state.value = AiRuntimeInstallState.Downloading(
                    bytesDownloaded = sessionState.totalBytesToDownload(),
                    totalBytes = sessionState.totalBytesToDownload().coerceAtLeast(1L),
                    statusLabel = "Verifying Local AI Engine..."
                )
            }
            SplitInstallSessionStatus.INSTALLING -> {
                _state.value = AiRuntimeInstallState.Downloading(
                    bytesDownloaded = sessionState.totalBytesToDownload(),
                    totalBytes = sessionState.totalBytesToDownload().coerceAtLeast(1L),
                    statusLabel = "Installing Local AI Engine..."
                )
            }
            SplitInstallSessionStatus.INSTALLED -> {
                onRuntimeModuleInstalled()
            }
            SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION -> {
                _state.value = AiRuntimeInstallState.RequiresConfirmation(
                    sessionId = sessionState.sessionId(),
                    sessionState = sessionState
                )
            }
            SplitInstallSessionStatus.CANCELING -> {
                _state.value = AiRuntimeInstallState.Downloading(
                    bytesDownloaded = sessionState.bytesDownloaded(),
                    totalBytes = sessionState.totalBytesToDownload().coerceAtLeast(1L),
                    statusLabel = "Cancelling..."
                )
            }
            SplitInstallSessionStatus.CANCELED -> {
                _state.value = AiRuntimeInstallState.NotInstalled(
                    note = "Local AI Engine download cancelled."
                )
            }
            SplitInstallSessionStatus.FAILED -> {
                val code = sessionState.errorCode()
                _state.value = AiRuntimeInstallState.Failed(
                    errorCode = code,
                    message = formatSplitError(code)
                )
            }
            else -> Unit
        }
    }

    init {
        runCatching { splitInstallManager.registerListener(stateListener) }
        refreshState()
    }

    fun refreshState() {
        if (bridge.isFactoryClassAvailable()) {
            scope.launch {
                bridge.getProviderOrNull()
                deviceTierManager.refreshTelemetry()
            }
            _state.value = AiRuntimeInstallState.Installed
            return
        }

        val installedInPlay = runCatching {
            splitInstallManager.installedModules.contains(DynamicAiRuntimeBridge.MODULE_NAME)
        }.getOrDefault(false)

        if (installedInPlay) {
            onRuntimeModuleInstalled()
            return
        }

        val current = _state.value
        if (current !is AiRuntimeInstallState.Downloading &&
            current !is AiRuntimeInstallState.RequiresConfirmation
        ) {
            _state.value = AiRuntimeInstallState.NotInstalled()
        }
    }

    fun installOnDemand() {
        refreshState()
        val current = _state.value
        if (current is AiRuntimeInstallState.Installed || current is AiRuntimeInstallState.Downloading) {
            return
        }

        val request = SplitInstallRequest.newBuilder()
            .addModule(DynamicAiRuntimeBridge.MODULE_NAME)
            .build()

        _state.value = AiRuntimeInstallState.Downloading(
            bytesDownloaded = 0L,
            totalBytes = DEFAULT_BYTES_ESTIMATE,
            statusLabel = "Requesting Local AI Engine..."
        )

        splitInstallManager.startInstall(request)
            .addOnSuccessListener { sessionId ->
                activeSessionId = sessionId
                Log.i(TAG, "Started Play Feature Delivery session=$sessionId for ${DynamicAiRuntimeBridge.MODULE_NAME}")
            }
            .addOnFailureListener { err ->
                val code = (err as? SplitInstallException)?.errorCode ?: SplitInstallErrorCode.INTERNAL_ERROR
                Log.w(TAG, "SplitInstall startInstall failed (code=$code): ${err.message}", err)
                _state.value = AiRuntimeInstallState.Failed(
                    errorCode = code,
                    message = formatSplitError(code, err.message)
                )
            }
    }

    fun launchConfirmation(
        activity: Activity?,
        launcher: ActivityResultLauncher<IntentSenderRequest>
    ) {
        val pending = _state.value as? AiRuntimeInstallState.RequiresConfirmation ?: return
        if (activity == null) return
        runCatching {
            splitInstallManager.startConfirmationDialogForResult(
                pending.sessionState,
                { intent: IntentSender, _: Int, fillInIntent, flagsMask, flagsValues, _: Int, _ ->
                    val req = IntentSenderRequest.Builder(intent)
                        .setFillInIntent(fillInIntent)
                        .setFlags(flagsValues, flagsMask)
                        .build()
                    launcher.launch(req)
                },
                CONFIRMATION_REQUEST_CODE
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed launching Play confirmation dialog: ${err.message}", err)
        }
    }

    fun cancelDownload() {
        val sid = activeSessionId
        if (sid > 0) {
            runCatching { splitInstallManager.cancelInstall(sid) }
        }
    }

    private fun onRuntimeModuleInstalled() {
        runCatching { SplitCompat.install(context) }
        val loaded = bridge.isFactoryClassAvailable()
        if (loaded) {
            scope.launch {
                bridge.getProviderOrNull()
                deviceTierManager.refreshTelemetry()
            }
            _state.value = AiRuntimeInstallState.Installed
        } else {
            _state.value = AiRuntimeInstallState.Failed(
                errorCode = SplitInstallErrorCode.MODULE_UNAVAILABLE,
                message = "AI Engine split downloaded; reopen the app once to finish loading native libraries."
            )
        }
    }

    private fun formatSplitError(code: Int, rawMessage: String? = null): String = when (code) {
        SplitInstallErrorCode.NETWORK_ERROR ->
            "Internet required once to download the ~26 MB Local AI Engine from Google Play."
        SplitInstallErrorCode.API_NOT_AVAILABLE,
        SplitInstallErrorCode.PLAY_STORE_NOT_FOUND ->
            "Google Play Store unavailable on this build. Install via Play Store or use the universal full APK."
        SplitInstallErrorCode.INSUFFICIENT_STORAGE ->
            "Insufficient free storage to install the Local AI Engine (~60 MB unpacked needed)."
        SplitInstallErrorCode.ACTIVE_SESSIONS_LIMIT_EXCEEDED ->
            "Another Play Store install is currently in progress. Retry in a moment."
        SplitInstallErrorCode.APP_NOT_OWNED ->
            "Play Feature Delivery requires installing from Google Play. For sideloaded or kiosk APKs, install the standalone bundled APK (built without -PusePlayDynamicAiRuntime=true)."
        SplitInstallErrorCode.MODULE_UNAVAILABLE ->
            "Local AI Engine pack is not yet published for this build signature. Upload to Play Internal Testing or use the universal APK."
        else -> rawMessage?.takeIf { it.isNotBlank() }
            ?: "Play Feature Delivery error (code=$code)."
    }

    companion object {
        private const val TAG = "DynamicAiRuntimeMgr"
        private const val DEFAULT_BYTES_ESTIMATE = 26L * 1024L * 1024L
        private const val CONFIRMATION_REQUEST_CODE = 4201
    }
}
