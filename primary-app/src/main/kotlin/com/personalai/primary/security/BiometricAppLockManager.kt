package com.personalai.primary.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.personalai.primary.BuildConfig

/**
 * Wraps AndroidX BiometricPrompt supporting strong biometrics with device PIN/pattern/password fallback.
 */
object BiometricAppLockManager {

    private const val PREFS_NAME = "sunbo_feature_flags"
    private const val KEY_VAULT_LOCK_ENFORCED = "vault_lock_enforced"

    @Volatile
    private var runtimeOverride: Boolean? = null

    /**
     * Master vault lock feature flag: disabled (`false`) by default for frictionless testing
     * and configurable at runtime via Settings, intent extra, or `-PenableVaultLock=true`
     * without requiring code changes.
     */
    val isLockEnforced: Boolean
        get() = runtimeOverride ?: BuildConfig.ENABLE_VAULT_LOCK

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        runtimeOverride = if (prefs.contains(KEY_VAULT_LOCK_ENFORCED)) {
            prefs.getBoolean(KEY_VAULT_LOCK_ENFORCED, BuildConfig.ENABLE_VAULT_LOCK)
        } else {
            null
        }
    }

    fun isLockEnforced(context: Context): Boolean {
        val cached = runtimeOverride
        if (cached != null) return cached
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_VAULT_LOCK_ENFORCED)) {
            prefs.getBoolean(KEY_VAULT_LOCK_ENFORCED, BuildConfig.ENABLE_VAULT_LOCK).also {
                runtimeOverride = it
            }
        } else {
            BuildConfig.ENABLE_VAULT_LOCK
        }
    }

    fun setLockFeatureFlag(context: Context, enabled: Boolean) {
        runtimeOverride = enabled
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VAULT_LOCK_ENFORCED, enabled)
            .apply()
    }

    fun clearLockFeatureFlagOverride(context: Context) {
        runtimeOverride = null
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_VAULT_LOCK_ENFORCED)
            .apply()
    }

    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun canAuthenticate(context: Context): Boolean {
        val mgr = BiometricManager.from(context)
        return mgr.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock Sunbo Executive Vault",
        subtitle: String = "Verify your identity to access offline intelligence",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isLockEnforced(activity)) {
            onSuccess()
            return
        }
        if (!canAuthenticate(activity)) {
            onError("Device lock screen / biometrics not configured in Android Settings.")
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            }
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()
        prompt.authenticate(promptInfo)
    }
}
