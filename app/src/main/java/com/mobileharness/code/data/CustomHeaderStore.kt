package com.mobileharness.code.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mobileharness.code.model.customHeadersMatchBaseUrl
import com.mobileharness.code.model.normalizeBaseUrl
import com.mobileharness.code.model.parseCustomHeaderLines
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted storage for Claude Code custom HTTP headers.
 *
 * Deliberately a separate store from [ApiKeyVault], for two reasons that the feature depends on:
 *
 *  - **Never an API key.** Headers are not credentials for a provider's key pool. Keeping them out
 *    of `pocket_secrets` means [ApiKeyVault.exportAll] (and therefore the in-app backup) never
 *    sees them, so a backup restore cannot drop a private header into a key slot or show it in the
 *    key list. Removing the last key for a provider therefore cannot delete its headers either.
 *  - **Bound to one endpoint.** A value is stored together with the base URL it was entered for.
 *    [load] returns it only while the configured base URL still matches, so re-pointing a provider
 *    at another host silently stops sending a token that host never had.
 *
 * Encryption uses its own Android Keystore alias, so neither the signing flow nor the API-key
 * vault can decrypt these values (and vice versa).
 */
class CustomHeaderStore(context: Context) {

    private val preferences =
        context.applicationContext.getSharedPreferences("pocket_custom_headers", Context.MODE_PRIVATE)

    /**
     * Stores [headers] for [scope], bound to [baseUrl]. Blank headers clear the entry.
     * Invalid header text is rejected and leaves any previously stored value untouched.
     */
    @Synchronized
    fun save(scope: String, baseUrl: String, headers: String): Boolean {
        val normalizedUrl = normalizeBaseUrl(baseUrl)
        if (headers.isBlank()) {
            remove(scope)
            return true
        }
        if (normalizedUrl.isEmpty()) return false
        // Reject before writing: an unparseable value must never reach the store, otherwise a
        // later load would hand the CLI text it cannot safely apply.
        if (parseCustomHeaderLines(headers) == null) return false
        val payload = JSONObject()
            .put("baseUrl", normalizedUrl)
            .put("headers", headers)
        return runCatching {
            putEncrypted(scope, payload.toString())
            true
        }.getOrDefault(false)
    }

    /** Returns the stored headers, or "" when unset, unreadable, or bound to a different URL. */
    @Synchronized
    fun load(scope: String, baseUrl: String): String {
        val payload = getEncrypted(scope) ?: return ""
        val stored = runCatching { JSONObject(payload) }.getOrNull() ?: return ""
        val storedBaseUrl = stored.optString("baseUrl")
        if (!customHeadersMatchBaseUrl(storedBaseUrl, baseUrl)) return ""
        val headers = stored.optString("headers")
        // A value written by an older build or a partial restore is re-validated on the way out.
        return if (headers.isBlank() || parseCustomHeaderLines(headers) == null) "" else headers
    }

    @Synchronized
    fun remove(scope: String) {
        preferences.edit().remove("$scope.iv").remove("$scope.blob").apply()
    }

    /** Whether any value at all is stored for [scope], regardless of its bound URL. */
    @Synchronized
    fun hasValue(scope: String): Boolean = preferences.contains("$scope.blob")

    private fun putEncrypted(scope: String, plaintext: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString("$scope.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("$scope.blob", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    private fun getEncrypted(scope: String): String? = runCatching {
        val iv = Base64.decode(preferences.getString("$scope.iv", null), Base64.NO_WRAP)
        val blob = Base64.decode(preferences.getString("$scope.blob", null), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(blob), Charsets.UTF_8)
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "mobileharness.custom-headers.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        /**
         * Storage key for one agent/provider pair. Namespaced by agent so the same provider id
         * configured for two agents can never share headers.
         */
        fun scopeFor(agentStableId: String, providerId: String): String =
            "$agentStableId/$providerId"
    }
}
