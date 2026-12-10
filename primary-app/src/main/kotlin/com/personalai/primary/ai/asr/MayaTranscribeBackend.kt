package com.personalai.primary.ai.asr

import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.personalai.primary.ai.contracts.AsrAccelerator
import com.personalai.primary.ai.contracts.AsrBackend
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.ai.contracts.AsrScriptMode
import com.personalai.primary.asr.AsrLanguageMode
import com.personalai.primary.asr.LanguageDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Primary Hinglish ASR backend: Maya Transcribe (`Qwen3-ASR-0.6B`) executed via `sherpa-onnx`
 * pinned to CPU (4 threads) or QNN/NPU so GPU remains completely free for LiteRT-LM.
 */
@Singleton
class MayaTranscribeBackend @Inject constructor() : AsrBackend {

    override val id: AsrBackendId = AsrBackendId.MAYA_TRANSCRIBE
    override val displayName: String = "Maya Transcribe (Qwen3-ASR 0.6B)"

    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var loadedDirPath: String? = null
    private var loadedModelLabel: String = "maya-qwen3-asr-0.6b"

    override fun isLoaded(): Boolean = recognizer != null
    override fun loadedModelId(): String? = if (recognizer != null) loadedModelLabel else null

    override suspend fun load(
        modelDirOrFile: File,
        threads: Int,
        accelerator: AsrAccelerator
    ): Result<Long> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(modelDirOrFile.exists() && modelDirOrFile.isDirectory) {
                    "Maya Transcribe directory not found: ${modelDirOrFile.absolutePath}. Push Qwen3-ASR-0.6B ONNX files into models/asr/maya-transcribe-qwen3-asr-0.6b/."
                }
                if (recognizer != null && loadedDirPath == modelDirOrFile.absolutePath) {
                    return@runCatching 0L
                }
                releaseLocked()

                val t0 = SystemClock.elapsedRealtime()
                val files = modelDirOrFile.walkTopDown().filter { it.isFile }.toList()
                val convFrontend = files.firstOrNull { it.name.contains("conv", ignoreCase = true) && it.extension == "onnx" }
                val encoder = files.firstOrNull { it.name.contains("encoder", ignoreCase = true) && it.extension == "onnx" }
                    ?: throw IllegalStateException("Missing encoder*.onnx in ${modelDirOrFile.name}/")
                val decoder = files.firstOrNull { it.name.contains("decoder", ignoreCase = true) && it.extension == "onnx" }
                    ?: throw IllegalStateException("Missing decoder*.onnx in ${modelDirOrFile.name}/")
                val tokenizerDir = files.firstOrNull { it.name == "vocab.json" || it.name == "tokenizer.json" }?.parentFile
                    ?: modelDirOrFile

                val provider = if (accelerator == AsrAccelerator.QNN_NPU && WavAudioUtils.resolveQnnBackendLibIfAvailable() != null) {
                    "qnn"
                } else {
                    "cpu"
                }

                val qwen3Config = OfflineQwen3AsrModelConfig(
                    convFrontend = convFrontend?.absolutePath.orEmpty(),
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                    tokenizer = tokenizerDir.absolutePath,
                    maxTotalLen = 512,
                    maxNewTokens = 192,
                    temperature = 0.0f,
                    topP = 1.0f,
                    seed = 42,
                    hotwords = ""
                )

                val modelConfig = OfflineModelConfig(
                    qwen3Asr = qwen3Config,
                    numThreads = threads.coerceIn(1, 6),
                    debug = false,
                    provider = provider,
                    modelType = "qwen3_asr"
                )

                val recConfig = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                    modelConfig = modelConfig,
                    decodingMethod = "greedy_search"
                )

                recognizer = OfflineRecognizer(assetManager = null, config = recConfig)
                loadedDirPath = modelDirOrFile.absolutePath
                loadedModelLabel = "maya-qwen3-asr-0.6b ($provider)"
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                Log.i(TAG, "Loaded Maya Transcribe ($provider, ${threads}T) in ${elapsed}ms")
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
        withContext(Dispatchers.Default) {
            runCatching {
                val rec = recognizer
                    ?: throw IllegalStateException("Maya Transcribe is not loaded. Sideload Qwen3-ASR-0.6B ONNX weights first.")
                val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
                val t0 = SystemClock.elapsedRealtime()

                val stream = rec.createStream()
                val rawResult = try {
                    when (request.languageMode) {
                        AsrLanguageMode.HINGLISH -> stream.setOption("language", "en,hi")
                        AsrLanguageMode.HINDI -> stream.setOption("language", "hi")
                        AsrLanguageMode.ENGLISH -> stream.setOption("language", "en")
                        AsrLanguageMode.AUTO -> Unit
                    }
                    when (request.scriptMode) {
                        AsrScriptMode.DEVANAGARI -> stream.setOption("script", "devanagari")
                        AsrScriptMode.ROMAN -> stream.setOption("script", "roman")
                        AsrScriptMode.BOTH -> stream.setOption("script", "both")
                        AsrScriptMode.CANONICAL -> Unit
                    }
                    stream.acceptWaveform(pcm.samples, pcm.sampleRateHz)
                    rec.decode(stream)
                    rec.getResult(stream)
                } finally {
                    stream.release()
                }

                val inferenceMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val text = rawResult.text.trim()
                onPartial?.invoke(text)

                val lang = LanguageDetector.normalizeAndRefine(rawResult.lang.ifBlank { request.languageMode.isoHint }, text)
                val scriptMeta = WavAudioUtils.classifyScript(text)
                val segments = WavAudioUtils.buildSegmentsFromSherpa(
                    text = text,
                    tokens = rawResult.tokens,
                    timestamps = rawResult.timestamps,
                    audioDurationMs = pcm.durationMs
                )
                val rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()

                AsrEngineResult(
                    text = text,
                    segments = segments,
                    detectedLanguage = lang,
                    scriptMetadata = scriptMeta,
                    confidence = if (text.isNotEmpty()) 0.92f else 0.0f,
                    backendId = id,
                    modelId = loadedModelLabel,
                    providerLabel = "Maya Transcribe • $loadedModelLabel",
                    inferenceMs = inferenceMs,
                    audioDurationMs = pcm.durationMs,
                    rtf = rtf
                )
            }
        }
    }

    private fun releaseLocked() {
        runCatching { recognizer?.release() }
        recognizer = null
        loadedDirPath = null
    }

    companion object {
        private const val TAG = "MayaTranscribeBackend"
    }
}
