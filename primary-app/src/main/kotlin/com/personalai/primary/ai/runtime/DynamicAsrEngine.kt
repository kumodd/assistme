package com.personalai.primary.ai.runtime

import android.os.SystemClock
import com.personalai.primary.ai.asr.WavAudioUtils
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.ai.contracts.TimedTranscriptSegment
import com.personalai.primary.asr.AndroidOnDeviceAsrProvider
import com.personalai.primary.asr.AsrRequest
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DynamicAsrEngine @Inject constructor(
    private val bridge: DynamicAiRuntimeBridge,
    private val settingsRepo: PrimarySettingsRepository,
    private val androidFallbackProvider: AndroidOnDeviceAsrProvider
) : AsrEngine {

    @Volatile
    private var localFallbackSelected = false

    private fun delegateOrNull(): AsrEngine? = bridge.getProviderOrNull()?.asrEngine

    override suspend fun preloadBackend(backendId: AsrBackendId): Result<Long> {
        val delegate = delegateOrNull()
        if (delegate != null) {
            return delegate.preloadBackend(backendId)
        }
        return if (backendId == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) {
            localFallbackSelected = true
            Result.success(0L)
        } else {
            Result.failure(bridge.requireInstallError(backendId.displayName))
        }
    }

    override suspend fun unloadStandbyBackends(except: AsrBackendId?) {
        delegateOrNull()?.unloadStandbyBackends(except)
        if (except == null) {
            localFallbackSelected = false
        }
    }

    override fun activeBackendId(): AsrBackendId? {
        return delegateOrNull()?.activeBackendId()
            ?: if (localFallbackSelected) AsrBackendId.ANDROID_ON_DEVICE_FALLBACK else null
    }

    override fun activeBackendLoaded(): Boolean {
        return delegateOrNull()?.activeBackendLoaded() ?: localFallbackSelected
    }

    override suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)?
    ): Result<AsrEngineResult> {
        val delegate = delegateOrNull()
        if (delegate != null) {
            return delegate.transcribe(request, onPartial)
        }
        val effectiveBackend = request.backendOverride ?: settingsRepo.getSettings().asrBackendId
        if (effectiveBackend == AsrBackendId.ANDROID_ON_DEVICE_FALLBACK) {
            localFallbackSelected = true
            return transcribeViaAndroidFallback(androidFallbackProvider, request, onPartial)
        }
        return Result.failure(bridge.requireInstallError(effectiveBackend.displayName))
    }

    companion object {
        suspend fun transcribeViaAndroidFallback(
            androidFallbackProvider: AndroidOnDeviceAsrProvider,
            request: AsrEngineRequest,
            onPartial: ((String) -> Unit)?
        ): Result<AsrEngineResult> {
            val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
            val t0 = SystemClock.elapsedRealtime()
            return androidFallbackProvider.transcribe(
                AsrRequest(
                    segmentId = request.segmentId,
                    wavBytes = request.wavBytes,
                    languageMode = request.languageMode
                )
            ).map { legacy ->
                val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val clean = legacy.text.trim()
                onPartial?.invoke(clean)
                AsrEngineResult(
                    text = clean,
                    segments = if (clean.isNotEmpty()) listOf(TimedTranscriptSegment(0L, pcm.durationMs, clean)) else emptyList(),
                    detectedLanguage = legacy.detectedLanguage,
                    scriptMetadata = WavAudioUtils.classifyScript(clean),
                    confidence = legacy.confidence,
                    backendId = AsrBackendId.ANDROID_ON_DEVICE_FALLBACK,
                    modelId = "android-soda",
                    providerLabel = legacy.providerName,
                    inferenceMs = inferenceMs,
                    audioDurationMs = pcm.durationMs,
                    rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
                )
            }
        }
    }
}
