/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Prevents untrusted modules from probing or leaking vibra's own account credentials. */
object SecretGuard {
    private val probeKeys = Regex(
        "innerTubeCookie|sp_dc|sp_key|visitorData|dataSyncId|sapisid|psid|lastfm_session",
        RegexOption.IGNORE_CASE,
    )
    private val secretValues = Regex(
        "(SAPISID|__Secure-3PAPISID|sp_dc=|Bearer\\s+[A-Za-z0-9._-]{20,})",
        RegexOption.IGNORE_CASE,
    )

    private val bearerRegex = Regex("(Bearer\\s+)[A-Za-z0-9._~+/=-]+", RegexOption.IGNORE_CASE)
    private val sapisidHashRegex = Regex("(SAPISIDHASH\\s+)[A-Za-z0-9._-]+", RegexOption.IGNORE_CASE)
    private val authTokenRegex = Regex("(Authorization\\s*[:=]\\s*Token\\s+)[^\\s,;\"'\\r\\n]+", RegexOption.IGNORE_CASE)
    private val userPathRegex = Regex("(/u/)[A-Za-z0-9._-]+")
    private val querySecretRegex = Regex("([?&](?:token|key|auth|secret|password)=)[^&\\s]+", RegexOption.IGNORE_CASE)
    private val namedCookieRegex =
        Regex(
            "(?<![A-Za-z0-9_-])((?:__Secure-3PAPISID|__Secure-1PAPISID|__Secure-3PSID|__Secure-1PSID|SAPISID|APISID|HSID|SSID|LOGIN_INFO|sp_dc|sp_key|innerTubeCookie|lastfm_session)\\s*=\\s*)[^;&\\s\"',)}\\]\\r\\n]+",
            RegexOption.IGNORE_CASE,
        )
    private val cookieHeaderRegex = Regex("((?:Set-)?Cookie\\s*:\\s*)([^\\r\\n]+)", RegexOption.IGNORE_CASE)
    private val cookiePairRegex = Regex("([^=;\\s]+\\s*=\\s*)[^;\\s\\r\\n]+")

    fun looksLikeSecretProbe(key: String): Boolean = probeKeys.containsMatchIn(key)

    fun containsSecret(value: String): Boolean = secretValues.containsMatchIn(value)

    fun redact(message: String): String =
        message
            .replace(bearerRegex, "$1***")
            .replace(sapisidHashRegex, "$1***")
            .replace(authTokenRegex, "$1***")
            .replace(userPathRegex, "$1***")
            .replace(querySecretRegex, "$1***")
            .replace(namedCookieRegex, "$1***")
            .replace(cookieHeaderRegex) { match ->
                val prefix = match.groupValues[1]
                val body = match.groupValues[2].replace(cookiePairRegex, "$1***")
                prefix + body
            }
}

/**
 * Isolated per-module key-value vault encrypted with Android Keystore AES-256-GCM.
 */
class ModuleVault private constructor(
    private val prefs: SharedPreferences,
    private val moduleDomain: String,
    private val seal: (String) -> String,
    private val open: (String) -> String?,
) {
    fun get(key: String): String? {
        if (SecretGuard.looksLikeSecretProbe(key)) return null
        val raw = prefs.getString(key, null) ?: return null
        return open(raw)
    }

    fun set(key: String, value: String?) {
        if (SecretGuard.looksLikeSecretProbe(key)) return
        if (value != null && SecretGuard.containsSecret(value)) return
        prefs.edit {
            if (value == null) remove(key) else putString(key, seal(value))
        }
    }

    fun clear() {
        prefs.edit { clear() }
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "vibra_module_vault_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun open(context: Context, moduleId: String): ModuleVault {
            val safeId = sanitizeSegment(moduleId)
            val prefs = context.getSharedPreferences("vibra_module_vault_$safeId", Context.MODE_PRIVATE)
            val domain = "module:$safeId"
            return ModuleVault(
                prefs = prefs,
                moduleDomain = domain,
                seal = { plain -> sealValue(domain, plain) },
                open = { stored -> openValue(domain, stored) },
            )
        }

        /** JVM unit-test factory using in-memory/plain SharedPreferences. */
        internal fun forTest(prefs: SharedPreferences, moduleId: String): ModuleVault =
            ModuleVault(prefs, "test:$moduleId", seal = { it }, open = { it })

        fun sanitizeSegment(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9._-]"), "_").take(64).ifBlank { "module" }

        private fun sealValue(domain: String, plain: String): String {
            val key = getOrCreateKey() ?: return "p:${Base64.encodeToString(plain.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(domain.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(IV_BYTES + encrypted.size)
            System.arraycopy(cipher.iv, 0, payload, 0, IV_BYTES)
            System.arraycopy(encrypted, 0, payload, IV_BYTES, encrypted.size)
            return "v1:${Base64.encodeToString(payload, Base64.NO_WRAP)}"
        }

        private fun openValue(domain: String, stored: String): String? {
            if (stored.startsWith("p:")) {
                return runCatching {
                    Base64.decode(stored.removePrefix("p:"), Base64.NO_WRAP).toString(Charsets.UTF_8)
                }.getOrNull()
            }
            if (!stored.startsWith("v1:")) return null
            val key = getOrCreateKey() ?: return null
            return runCatching {
                val payload = Base64.decode(stored.removePrefix("v1:"), Base64.NO_WRAP)
                if (payload.size <= IV_BYTES) return null
                val iv = payload.copyOfRange(0, IV_BYTES)
                val cipherText = payload.copyOfRange(IV_BYTES, payload.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                cipher.updateAAD(domain.toByteArray(Charsets.UTF_8))
                cipher.doFinal(cipherText).toString(Charsets.UTF_8)
            }.getOrNull()
        }

        @Synchronized
        private fun getOrCreateKey(): SecretKey? = runCatching {
            val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                generator.init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
                generator.generateKey()
            }
        }.getOrNull()
    }
}
