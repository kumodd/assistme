package com.personalai.primary.ai.asr

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.personalai.primary.ai.contracts.AsrAccelerator
import com.personalai.primary.ai.contracts.AsrBackend
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.ai.contracts.TimedTranscriptSegment
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.LanguageDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turnkey Whisper Large v3 Turbo fallback supporting:
 * 1. `whisper.cpp` GGML/GGUF `.bin` (`Q4_K_M`, `Q5_K_M`, `Q8_0`) via `whisper-android` JNI (CPU threads)
 * 2. `sherpa-onnx` ONNX Whisper (`encoder*.onnx`, `decoder*.onnx`, `tokens.txt`) pinned to CPU 4 threads.
 */
@Singleton
class WhisperTurboBackend @Inject constructor(
    @ApplicationContext private val context: Context
) : AsrBackend {

    override val id: AsrBackendId = AsrBackendId.WHISPER_TURBO
    override val displayName: String = "Whisper Large v3 Turbo"

    private val mutex = Mutex()
    @Volatile
    private var activeVariantId: AsrBackendId = AsrBackendId.WHISPER_TURBO
    private var whisperModel: WhisperModel? = null
    private var sherpaRecognizer: OfflineRecognizer? = null
    private var loadedSourcePath: String? = null
    private var loadedModelName: String = "whisper-large-v3-turbo"
    private var loadedThreads: Int = 4

    fun setActiveVariant(variant: AsrBackendId) {
        activeVariantId = variant
    }

    override fun isLoaded(): Boolean = whisperModel != null || sherpaRecognizer != null
    override fun loadedModelId(): String? = if (isLoaded()) loadedModelName else null

    override suspend fun load(
        modelDirOrFile: File,
        threads: Int,
        accelerator: AsrAccelerator
    ): Result<Long> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(modelDirOrFile.exists()) {
                    "Whisper Turbo path not found: ${modelDirOrFile.absolutePath}"
                }
                if (isLoaded() && loadedSourcePath == modelDirOrFile.absolutePath) {
                    return@runCatching 0L
                }
                releaseLocked()

                val t0 = SystemClock.elapsedRealtime()
                loadedThreads = threads.coerceIn(1, 6)

                val ggmlBin = if (modelDirOrFile.isFile && (modelDirOrFile.extension == "bin" || modelDirOrFile.extension == "gguf")) {
                    modelDirOrFile
                } else {
                    modelDirOrFile.walkTopDown().firstOrNull {
                        it.isFile && (it.extension.equals("bin", ignoreCase = true) || it.extension.equals("gguf", ignoreCase = true))
                    }
                }

                if (ggmlBin != null) {
                    val loaded = Whisper.loadModel(context, ggmlBin.absolutePath)
                    whisperModel = loaded
                    loadedSourcePath = modelDirOrFile.absolutePath
                    loadedModelName = ggmlBin.name
                    val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                    Log.i(TAG, "Loaded whisper.cpp model ${ggmlBin.name} (${loadedThreads}T) in ${elapsed}ms")
                    return@runCatching elapsed
                }

                // Fallback: sherpa-onnx Whisper ONNX layout
                val files = modelDirOrFile.walkTopDown().filter { it.isFile }.toList()
                val encoder = files.firstOrNull { it.name.contains("encoder", ignoreCase = true) && it.extension == "onnx" }
                    ?: throw IllegalStateException("Missing Whisper .bin/GGUF or encoder*.onnx in ${modelDirOrFile.name}")
                val decoder = files.firstOrNull { it.name.contains("decoder", ignoreCase = true) && it.extension == "onnx" }
                    ?: throw IllegalStateException("Missing Whisper decoder*.onnx in ${modelDirOrFile.name}")
                val tokens = files.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.extension == "txt" }
                    ?: throw IllegalStateException("Missing Whisper tokens.txt in ${modelDirOrFile.name}")

                val rec = OfflineRecognizer(
                    assetManager = null,
                    config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                        modelConfig = OfflineModelConfig(
                            whisper = OfflineWhisperModelConfig(
                                encoder = encoder.absolutePath,
                                decoder = decoder.absolutePath,
                                language = "",
                                task = "transcribe",
                                tailPaddings = -1,
                                enableTokenTimestamps = true,
                                enableSegmentTimestamps = true
                            ),
                            tokens = tokens.absolutePath,
                            numThreads = loadedThreads,
                            debug = false,
                            provider = "cpu",
                            modelType = "whisper"
                        ),
                        decodingMethod = "greedy_search"
                    )
                )
                sherpaRecognizer = rec
                loadedSourcePath = modelDirOrFile.absolutePath
                loadedModelName = "${encoder.nameWithoutExtension} (sherpa-onnx)"
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                Log.i(TAG, "Loaded sherpa-onnx Whisper ${loadedModelName} (${loadedThreads}T) in ${elapsed}ms")
                elapsed
            }.onFailure {
                releaseLocked()
            }
        }
    }

    override suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) { releaseLocked() }
    }

    override suspend fun transcribe(
        request: AsrEngineRequest,
        onPartial: ((String) -> Unit)?
    ): Result<AsrEngineResult> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
                val t0 = SystemClock.elapsedRealtime()

                val cppModel = whisperModel
                if (cppModel != null) {
                    val tempWav = File(context.cacheDir, "whisper_tmp_${request.segmentId}.wav")
                    val res = try {
                        tempWav.writeBytes(request.wavBytes)
                        val langCode = when (request.languageMode) {
                            AsrLanguageMode.ENGLISH -> "en"
                            AsrLanguageMode.HINDI -> "hi"
                            AsrLanguageMode.HINGLISH, AsrLanguageMode.AUTO -> "auto"
                        }
                        Whisper.transcribe(
                            cppModel,
                            tempWav.absolutePath,
                            WhisperConfig(
                                language = langCode,
                                translate = false,
                                threads = loadedThreads,
                                maxSegmentLength = 0,
                                printTimestamps = true
                            )
                        )
                    } finally {
                        PrimaryEncryptedAudioStorage.secureShredFile(tempWav)
                    }
                    val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                    val cleanText = res.text.trim()
                    onPartial?.invoke(cleanText)
                    val timedSegs = res.segments.map {
                        TimedTranscriptSegment(it.startMs, maxOf(it.endMs, it.startMs + 50L), it.text.trim())
                    }.ifEmpty {
                        if (cleanText.isNotEmpty()) listOf(TimedTranscriptSegment(0L, pcm.durationMs, cleanText)) else emptyList()
                    }
                    val lang = LanguageDetector.normalizeAndRefine(request.languageMode.isoHint, cleanText)
                    val variant = activeVariantId
                    return@runCatching AsrEngineResult(
                        text = cleanText,
                        segments = timedSegs,
                        detectedLanguage = lang,
                        scriptMetadata = WavAudioUtils.classifyScript(cleanText),
                        confidence = if (cleanText.isNotEmpty()) 0.89f else 0.0f,
                        backendId = variant,
                        modelId = loadedModelName,
                        providerLabel = "${variant.displayName} • $loadedModelName",
                        inferenceMs = inferenceMs,
                        audioDurationMs = pcm.durationMs,
                        rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
                    )
                }

                val rec = sherpaRecognizer
                    ?: throw IllegalStateException("Whisper Turbo is not loaded. Sideload model into models/asr/whisper-large-v3-turbo/.")
                val stream = rec.createStream()
                val res = try {
                    stream.acceptWaveform(pcm.samples, pcm.sampleRateHz)
                    rec.decode(stream)
                    rec.getResult(stream)
                } finally {
                    stream.release()
                }
                val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val cleanText = res.text.trim()
                onPartial?.invoke(cleanText)
                val lang = LanguageDetector.normalizeAndRefine(res.lang.ifBlank { request.languageMode.isoHint }, cleanText)
                val variant = activeVariantId
                AsrEngineResult(
                    text = cleanText,
                    segments = WavAudioUtils.buildSegmentsFromSherpa(cleanText, res.tokens, res.timestamps, pcm.durationMs),
                    detectedLanguage = lang,
                    scriptMetadata = WavAudioUtils.classifyScript(cleanText),
                    confidence = if (cleanText.isNotEmpty()) 0.89f else 0.0f,
                    backendId = variant,
                    modelId = loadedModelName,
                    providerLabel = "${variant.displayName} • $loadedModelName",
                    inferenceMs = inferenceMs,
                    audioDurationMs = pcm.durationMs,
                    rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
                )
            }
        }
    }

    private fun releaseLocked() {
        whisperModel?.let { runCatching { Whisper.releaseModel(it) } }
        whisperModel = null
        runCatching { sherpaRecognizer?.release() }
        sherpaRecognizer = null
        loadedSourcePath = null
    }

    companion object {
        private const val TAG = "WhisperTurboBackend"
    }
}
