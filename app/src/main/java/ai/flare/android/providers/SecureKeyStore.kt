package ai.flare.android.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Hardware-backed Android Keystore credential storage for user-supplied API keys.
 * Keys are encrypted at rest with AES256-GCM and never written to plaintext files or logs.
 */
interface KeyStore {
    fun getApiKey(vendor: ProviderVendor): String
    fun setApiKey(vendor: ProviderVendor, key: String)
    fun clearApiKey(vendor: ProviderVendor)
    fun hasApiKey(vendor: ProviderVendor): Boolean = getApiKey(vendor).isNotBlank()
    fun getSelectedVendor(): ProviderVendor
    fun setSelectedVendor(vendor: ProviderVendor)
    fun getModelOverride(vendor: ProviderVendor): String
    fun setModelOverride(vendor: ProviderVendor, model: String)
    fun getCustomBaseUrl(): String
    fun setCustomBaseUrl(url: String)
}

class SecureKeyStore(context: Context) : KeyStore {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "flare_secure_creds",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    override fun getApiKey(vendor: ProviderVendor): String =
        prefs.getString("key_${vendor.id}", "").orEmpty().trim()

    override fun setApiKey(vendor: ProviderVendor, key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) {
            clearApiKey(vendor)
        } else {
            prefs.edit().putString("key_${vendor.id}", clean).apply()
        }
    }

    override fun clearApiKey(vendor: ProviderVendor) {
        prefs.edit().remove("key_${vendor.id}").apply()
    }

    override fun getSelectedVendor(): ProviderVendor =
        ProviderVendor.fromId(prefs.getString("selected_vendor", ProviderVendor.GEMINI.id))

    override fun setSelectedVendor(vendor: ProviderVendor) {
        prefs.edit().putString("selected_vendor", vendor.id).apply()
    }

    override fun getModelOverride(vendor: ProviderVendor): String =
        prefs.getString("model_${vendor.id}", "").orEmpty().trim()

    override fun setModelOverride(vendor: ProviderVendor, model: String) {
        prefs.edit().putString("model_${vendor.id}", model.trim()).apply()
    }

    override fun getCustomBaseUrl(): String =
        prefs.getString("custom_base_url", "").orEmpty().trim()

    override fun setCustomBaseUrl(url: String) {
        prefs.edit().putString("custom_base_url", url.trim()).apply()
    }

    companion object {
        private val secretPatterns = listOf(
            Regex("AIza[0-9A-Za-z\\-_]{20,}"),
            Regex("sk-[0-9A-Za-z\\-_]{20,}"),
            Regex("gsk_[0-9A-Za-z\\-_]{20,}"),
            Regex("nvapi-[0-9A-Za-z\\-_]{20,}"),
            Regex("(?i)(?:key|token|authorization)=[^&\\s]+")
        )

        /** Scrub API keys from any error string before displaying or logging. */
        fun scrubSecrets(text: String): String {
            var out = text
            for (rx in secretPatterns) {
                out = rx.replace(out, "<redacted>")
            }
            return out
        }
    }
}
