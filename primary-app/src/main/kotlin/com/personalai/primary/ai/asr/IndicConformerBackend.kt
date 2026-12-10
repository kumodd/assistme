package com.personalai.primary.ai.asr

import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.QnnConfig
import com.personalai.primary.ai.contracts.AsrAccelerator
import com.personalai.primary.ai.contracts.AsrBackend
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.AsrEngineRequest
import com.personalai.primary.ai.contracts.AsrEngineResult
import com.personalai.primary.asr.LanguageDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ultra-low battery ASR backend powered by AI4Bharat IndicConformer (120M Hindi / 600M Multilingual)
 * running via `sherpa-onnx` on CPU (4 threads) or QNN.
 */
@Singleton
class IndicConformerBackend @Inject constructor() : AsrBackend {

    override val id: AsrBackendId = AsrBackendId.INDIC_CONFORMER
    override val displayName: String = "IndicConformer (AI4Bharat)"

    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var loadedDirPath: String? = null
    private var loadedModelName: String = "indic-conformer"

    override fun isLoaded(): Boolean = recognizer != null
    override fun loadedModelId(): String? = if (recognizer != null) loadedModelName else null

    override suspend fun load(
        modelDirOrFile: File,
        threads: Int,
        accelerator: AsrAccelerator
    ): Result<Long> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                require(modelDirOrFile.exists() && modelDirOrFile.isDirectory) {
                    "IndicConformer directory not found: ${modelDirOrFile.absolutePath}"
                }
                if (recognizer != null && loadedDirPath == modelDirOrFile.absolutePath) {
                    return@runCatching 0L
                }
                releaseLocked()

                val t0 = SystemClock.elapsedRealtime()
                val files = modelDirOrFile.walkTopDown().filter { it.isFile }.toList()
                val tokens = files.firstOrNull { it.name.contains("tokens", ignoreCase = true) && it.extension == "txt" }
                    ?: throw IllegalStateException("Missing tokens.txt in ${modelDirOrFile.name}/")

                val encoder = files.firstOrNull { it.name.contains("encoder", ignoreCase = true) && it.extension == "onnx" }
                val decoder = files.firstOrNull { it.name.contains("decoder", ignoreCase = true) && it.extension == "onnx" }
                val joiner = files.firstOrNull { it.name.contains("joiner", ignoreCase = true) && it.extension == "onnx" }
                val ctcModel = files.firstOrNull {
                    it.extension == "onnx" && (it.name.contains("model", ignoreCase = true) || it.name.contains("ctc", ignoreCase = true))
                }

                val qnnLib = if (accelerator == AsrAccelerator.QNN_NPU) WavAudioUtils.resolveQnnBackendLibIfAvailable() else null
                val provider = if (qnnLib != null) "qnn" else "cpu"

                val modelConfig = if (encoder != null && decoder != null && joiner != null) {
                    loadedModelName = "indic-conformer-rnnt ($provider)"
                    OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            joiner = joiner.absolutePath,
                            qnnConfig = if (qnnLib != null) QnnConfig(backendLib = qnnLib) else QnnConfig()
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = threads.coerceIn(1, 4),
                        debug = false,
                        provider = provider,
                        modelType = "nemo_transducer"
                    )
                } else {
                    val modelFile = ctcModel ?: encoder
                        ?: throw IllegalStateException("Missing NeMo Conformer ONNX model in ${modelDirOrFile.name}/")
                    loadedModelName = "${modelFile.nameWithoutExtension} ($provider)"
                    OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                        tokens = tokens.absolutePath,
                        numThreads = threads.coerceIn(1, 4),
                        debug = false,
                        provider = provider,
                        modelType = "nemo_ctc"
                    )
                }

                recognizer = OfflineRecognizer(
                    assetManager = null,
                    config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                        modelConfig = modelConfig,
                        decodingMethod = "greedy_search"
                    )
                )
                loadedDirPath = modelDirOrFile.absolutePath
                val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                Log.i(TAG, "Loaded $loadedModelName (${threads}T) in ${elapsed}ms")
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
                    ?: throw IllegalStateException("IndicConformer is not loaded. Sideload into models/asr/indic-conformer/.")
                val pcm = WavAudioUtils.decodeWavToMono16k(request.wavBytes, request.sampleRateHz)
                val t0 = SystemClock.elapsedRealtime()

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

                val lang = LanguageDetector.normalizeAndRefine(res.lang.ifBlank { request.languageMode.isoHint ?: "hi" }, cleanText)
                AsrEngineResult(
                    text = cleanText,
                    segments = WavAudioUtils.buildSegmentsFromSherpa(cleanText, res.tokens, res.timestamps, pcm.durationMs),
                    detectedLanguage = lang,
                    scriptMetadata = WavAudioUtils.classifyScript(cleanText),
                    confidence = if (cleanText.isNotEmpty()) 0.87f else 0.0f,
                    backendId = id,
                    modelId = loadedModelName,
                    providerLabel = "IndicConformer • $loadedModelName",
                    inferenceMs = inferenceMs,
                    audioDurationMs = pcm.durationMs,
                    rtf = inferenceMs.toFloat() / pcm.durationMs.coerceAtLeast(1L).toFloat()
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
        private const val TAG = "IndicConformerBackend"
    }
}
