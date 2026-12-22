package com.personalai.ai_runtime

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.Keep
import com.personalai.primary.ai.asr.AsrRuntimeEngine
import com.personalai.primary.ai.asr.Gemma4NativeAudioBackend
import com.personalai.primary.ai.asr.IndicConformerBackend
import com.personalai.primary.ai.asr.MayaTranscribeBackend
import com.personalai.primary.ai.asr.WhisperTurboBackend
import com.personalai.primary.ai.contracts.AiRuntimeDependencies
import com.personalai.primary.ai.contracts.AiRuntimeSpeakerDiarizationBackend
import com.personalai.primary.ai.contracts.AiRuntimeSpeakerEmbeddingBackend
import com.personalai.primary.ai.contracts.AsrEngine
import com.personalai.primary.ai.contracts.DynamicAiRuntimeFactory
import com.personalai.primary.ai.contracts.DynamicAiRuntimeProvider
import com.personalai.primary.ai.contracts.EmbeddingEngine
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.embeddings.EmbeddingRuntimeEngine
import com.personalai.primary.ai.embeddings.LiteRtEmbeddingEngine
import com.personalai.primary.ai.embeddings.OnnxMultilingualE5EmbeddingEngine
import com.personalai.primary.ai.llm.LiteRtLmEngine

@Keep
class DynamicAiRuntimeFactoryImpl : DynamicAiRuntimeFactory {

    override fun create(deps: AiRuntimeDependencies): DynamicAiRuntimeProvider {
        val ctx = deps.applicationContext

        val llm = LiteRtLmEngine(ctx)
        val liteRtEmbedder = LiteRtEmbeddingEngine(ctx)
        val onnxE5Embedder = OnnxMultilingualE5EmbeddingEngine()
        val embedding = EmbeddingRuntimeEngine(
            modelRegistry = deps.modelRegistry,
            settingsRepo = deps.settingsRepoSafe(),
            liteRtEmbedder = liteRtEmbedder,
            onnxE5Embedder = onnxE5Embedder,
            allowImplicitAutoLoad = { !llm.isLoaded() || !isCompactLowRamDevice(ctx) }
        )

        val maya = MayaTranscribeBackend()
        val whisper = WhisperTurboBackend(ctx)
        val indic = IndicConformerBackend()
        val gemma4Audio = Gemma4NativeAudioBackend(llm)
        val asr = AsrRuntimeEngine(
            modelRegistry = deps.modelRegistry,
            settingsRepo = deps.settingsRepository,
            mayaBackend = maya,
            whisperBackend = whisper,
            indicConformerBackend = indic,
            gemma4NativeAudioBackend = gemma4Audio,
            androidFallbackProvider = deps.androidFallbackAsrProvider
        )

        val diarization = SherpaSpeakerDiarizationBackend(deps.modelRegistry)
        val speakerEmbedding = SherpaSpeakerEmbeddingBackend(deps.modelRegistry)

        return object : DynamicAiRuntimeProvider {
            override val llmEngine: LlmEngine = llm
            override val asrEngine: AsrEngine = asr
            override val embeddingEngine: EmbeddingEngine = embedding
            override val speakerDiarizationBackend: AiRuntimeSpeakerDiarizationBackend = diarization
            override val speakerEmbeddingBackend: AiRuntimeSpeakerEmbeddingBackend = speakerEmbedding
        }
    }

    private fun AiRuntimeDependencies.settingsRepoSafe() = settingsRepository

    private fun isCompactLowRamDevice(ctx: Context): Boolean = runCatching {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem in 1L..6_200_000_000L
    }.getOrDefault(false)
}
