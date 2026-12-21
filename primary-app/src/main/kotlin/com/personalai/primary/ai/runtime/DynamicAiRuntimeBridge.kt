package com.personalai.primary.ai.runtime

import android.content.Context
import android.util.Log
import com.personalai.primary.ai.contracts.AiRuntimeDependencies
import com.personalai.primary.ai.contracts.DynamicAiRuntimeFactory
import com.personalai.primary.ai.contracts.DynamicAiRuntimeProvider
import com.personalai.primary.ai.models.LocalModelRegistry
import com.personalai.primary.asr.AndroidOnDeviceAsrProvider
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lazy reflection bridge into the `:ai_runtime` Play Feature Delivery module.
 * Safe to call even when the dynamic feature APK is not yet installed.
 */
@Singleton
class DynamicAiRuntimeBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelRegistry: LocalModelRegistry,
    private val settingsRepository: PrimarySettingsRepository,
    private val androidFallbackAsrProvider: AndroidOnDeviceAsrProvider
) {
    private val lock = Any()

    @Volatile
    private var cachedProvider: DynamicAiRuntimeProvider? = null

    fun isFactoryClassAvailable(): Boolean = runCatching {
        Class.forName(FACTORY_CLASS_NAME)
        true
    }.getOrDefault(false)

    fun isProviderInitialized(): Boolean = cachedProvider != null

    fun getProviderOrNull(): DynamicAiRuntimeProvider? {
        cachedProvider?.let { return it }
        return synchronized(lock) {
            cachedProvider?.let { return@synchronized it }
            val loaded = tryCreateProvider()
            if (loaded != null) {
                cachedProvider = loaded
            }
            loaded
        }
    }

    fun requireInstallError(capabilityLabel: String): IllegalStateException =
        IllegalStateException(
            "Local AI Engine Pack (~26 MB) is required for $capabilityLabel. Install it from Models or Sovereign Vault."
        )

    private fun tryCreateProvider(): DynamicAiRuntimeProvider? {
        return try {
            val clazz = Class.forName(FACTORY_CLASS_NAME)
            val factory = clazz.getDeclaredConstructor().newInstance() as DynamicAiRuntimeFactory
            val freshContext = runCatching {
                context.createPackageContext(context.packageName, 0)
            }.getOrDefault(context)
            factory.create(
                AiRuntimeDependencies(
                    applicationContext = freshContext,
                    modelRegistry = modelRegistry,
                    settingsRepository = settingsRepository,
                    androidFallbackAsrProvider = androidFallbackAsrProvider
                )
            )
        } catch (t: Throwable) {
            Log.d(TAG, ":ai_runtime provider unavailable yet: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    companion object {
        const val MODULE_NAME = "ai_runtime"
        private const val TAG = "DynamicAiRuntimeBridge"
        private const val FACTORY_CLASS_NAME = "com.personalai.ai_runtime.DynamicAiRuntimeFactoryImpl"
    }
}
