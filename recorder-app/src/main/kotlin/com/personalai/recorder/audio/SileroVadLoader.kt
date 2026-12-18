package com.personalai.recorder.audio

import android.content.Context

data class VadResolution(
    val engine: VadEngine,
    val label: String,
    val fallbackReason: String?
)

/**
 * Safely resolves [SileroOnnxVadEngine] when the `:ai_runtime` dynamic feature (containing
 * `onnxruntime-android` and `assets/models/silero_vad.onnx`) is installed, otherwise cleanly
 * returning [EnergyFallbackVadEngine] without triggering class-verification errors in base.
 */
object SileroVadLoader {

    fun createOrFallback(
        context: Context,
        sampleRateHz: Int,
        frameSizeSamples: Int
    ): VadResolution {
        return try {
            // Refresh package context so newly installed dynamic-feature assets are visible immediately.
            val freshContext = runCatching {
                context.createPackageContext(context.packageName, 0)
            }.getOrDefault(context)
            val modelBytes = freshContext.assets.open("models/silero_vad.onnx").use { it.readBytes() }
            val engine = createSileroReflective(modelBytes, sampleRateHz, frameSizeSamples)
            VadResolution(
                engine = engine,
                label = "Silero ONNX",
                fallbackReason = null
            )
        } catch (t: Throwable) {
            val detail = "${t.javaClass.simpleName}: ${t.message ?: "AI runtime pack not installed"}"
            VadResolution(
                engine = EnergyFallbackVadEngine(
                    sampleRateHz = sampleRateHz,
                    frameSizeSamples = frameSizeSamples
                ),
                label = "Energy Fallback",
                fallbackReason = detail
            )
        }
    }

    private fun createSileroReflective(
        modelBytes: ByteArray,
        sampleRateHz: Int,
        frameSizeSamples: Int
    ): VadEngine {
        val clazz = Class.forName("com.personalai.recorder.audio.SileroOnnxVadEngine")
        val ctor = clazz.getConstructor(
            ByteArray::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        return ctor.newInstance(modelBytes, sampleRateHz, frameSizeSamples) as VadEngine
    }
}
