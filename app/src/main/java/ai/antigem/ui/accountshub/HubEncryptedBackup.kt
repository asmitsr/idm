package ai.antigem.ui.accountshub

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup / encrypted sync payload (new).
 *
 * What goes inside: account names + providers + categories, notebook,
 * vault favourites and own prompts, custom sites, prompt shortcuts and
 * proxy-pool labels/hosts. What NEVER goes inside: cookies, sessions,
 * passwords, the PIN or its hash, API keys, WebDAV credentials, or proxy
 * credentials. Restoring therefore recreates the list and the user signs
 * in again on each provider's own page — same rule as the existing
 * WebDAV/LAN metadata sync.
 *
 * Crypto: AES-256-GCM, key from the user's passphrase with
 * PBKDF2-HmacSHA256 (120k iterations, random 16-byte salt, random
 * 12-byte IV). The passphrase is never stored. A wrong passphrase fails
 * the GCM tag check and returns null instead of partial data.
 *
 * The same envelope is used for a file backup and for encrypted sync:
 * encrypt first, then hand the text to the existing WebDAV/LAN transport
 * (or a file the user keeps). Transport code is unchanged.
 */
object HubEncryptedBackup {
    private const val MAGIC = "IDM-HUB-BACKUP-1"
    private const val ITERATIONS = 120_000

    /** Plain metadata JSON (same spirit as exportHubMetadata, wider). */
    fun buildPayload(
        accounts: List<HubAccount>,
        categories: Map<String, HubCategory>,
        notebook: String,
        vaultSavedIds: Set<String>,
        ownPrompts: List<HubVaultPrompt>,
        customSites: List<HubCustomSite>,
        shortcuts: List<HubPromptShortcut>,
        proxyPools: List<HubProxyPool>
    ): String {
        val acc = JSONArray()
        accounts.forEach { a ->
            acc.put(
                JSONObject().put("name", a.name).put("providerId", a.providerId)
                    .put("category", hubCategoryOf(a, categories).name)
            )
        }
        val own = JSONArray()
        ownPrompts.forEach { p ->
            own.put(
                JSONObject().put("id", p.id).put("category", p.category)
                    .put("title", p.title).put("body", p.body)
            )
        }
        val sites = JSONArray()
        customSites.forEach { s ->
            sites.put(JSONObject().put("name", s.name).put("url", s.url))
        }
        val cuts = JSONArray()
        shortcuts.forEach { s ->
            cuts.put(
                JSONObject().put("keyword", s.keyword).put("title", s.title)
                    .put("body", s.body)
            )
        }
        val pools = JSONArray()
        proxyPools.forEach { p ->
            // Host/port only; pool entries never carry credentials.
            pools.put(
                JSONObject().put("label", p.label).put("rule", p.rule)
                    .put("bypass", p.bypass)
            )
        }
        val saved = JSONArray()
        vaultSavedIds.sorted().forEach { saved.put(it) }
        return JSONObject()
            .put("version", 1)
            .put("accounts", acc)
            .put("notebook", notebook)
            .put("vaultSavedIds", saved)
            .put("ownPrompts", own)
            .put("customSites", sites)
            .put("shortcuts", cuts)
            .put("proxyPools", pools)
            .toString()
    }

    /** Encrypts [payload] into a self-describing text envelope. */
    fun encrypt(payload: String, passphrase: String): String? {
        if (passphrase.length < 8) return null
        return runCatching {
            val random = SecureRandom()
            val salt = ByteArray(16).also { random.nextBytes(it) }
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                deriveKey(passphrase, salt),
                GCMParameterSpec(128, iv)
            )
            val sealed = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
            JSONObject()
                .put("magic", MAGIC)
                .put("kdf", "PBKDF2-HmacSHA256")
                .put("iterations", ITERATIONS)
                .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("data", Base64.encodeToString(sealed, Base64.NO_WRAP))
                .toString(2)
        }.getOrNull()
    }

    /** Decrypts an envelope; null on wrong passphrase or damaged data. */
    fun decrypt(envelope: String, passphrase: String): String? = runCatching {
        val o = JSONObject(envelope)
        if (o.optString("magic") != MAGIC) return null
        val salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(o.getString("iv"), Base64.NO_WRAP)
        val sealed = Base64.decode(o.getString("data"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            deriveKey(passphrase, salt),
            GCMParameterSpec(128, iv)
        )
        String(cipher.doFinal(sealed), Charsets.UTF_8)
    }.getOrNull()

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    /** Counts for a restore preview, shown before anything is applied. */
    data class Preview(
        val accounts: Int,
        val ownPrompts: Int,
        val customSites: Int,
        val shortcuts: Int,
        val proxyPools: Int,
        val hasNotebook: Boolean
    )

    fun preview(payload: String): Preview? = runCatching {
        val o = JSONObject(payload)
        Preview(
            accounts = o.optJSONArray("accounts")?.length() ?: 0,
            ownPrompts = o.optJSONArray("ownPrompts")?.length() ?: 0,
            customSites = o.optJSONArray("customSites")?.length() ?: 0,
            shortcuts = o.optJSONArray("shortcuts")?.length() ?: 0,
            proxyPools = o.optJSONArray("proxyPools")?.length() ?: 0,
            hasNotebook = o.optString("notebook").isNotBlank()
        )
    }.getOrNull()
}
