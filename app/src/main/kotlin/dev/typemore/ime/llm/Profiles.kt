package dev.typemore.ime.llm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.typemore.ime.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Profile(val id: Long, var name: String, var anthropic: Boolean, var url: String, var model: String, var key: String, var extra: String, var on: Boolean = true) {
    fun copy() = Profile(id, name, anthropic, url, model, key, extra, on)
    val ready get() = url.isNotBlank() && model.isNotBlank() && (key.isNotBlank() || Providers.of(url) == null)
}

/** API keys are encrypted with a hardware-backed key that never leaves the device and is not backed up. */
object Vault {
    private const val ALIAS = "typemore-llm"
    private fun key(): SecretKey { val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()) }.generateKey() }
    fun seal(s: String): String { if (s.isEmpty()) return ""; val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP) }
    /** Empty when the key store was wiped (restored backup, factory reset): the user simply enters the key again. */
    fun open(s: String): String = if (s.isEmpty()) "" else runCatching { val b = Base64.decode(s, Base64.NO_WRAP); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)); String(c.doFinal(b, 12, b.size - 12)) }.getOrDefault("")
}

object Profiles {
    private var cache: List<Profile>? = null
    @Synchronized fun all(): List<Profile> = cache ?: runCatching { val a = JSONArray(Prefs.sp.getString("llm_profiles", "[]")); List(a.length()) { val o = a.getJSONObject(it); Profile(o.getLong("id"), o.getString("name"), o.getBoolean("anthropic"), o.getString("url"), o.getString("model"), Vault.open(o.optString("key")), o.optString("extra"), o.optBoolean("on", true)) } }.getOrDefault(emptyList()).also { cache = it }
    /** @return false when the system key store refused: the keys then work until the keyboard restarts, but are never written in the clear. */
    @Synchronized fun store(v: List<Profile>): Boolean { cache = v; var ok = true; Prefs.sp.edit().putString("llm_profiles", JSONArray(v.map { JSONObject().put("id", it.id).put("name", it.name).put("anthropic", it.anthropic).put("url", it.url).put("model", it.model).put("key", runCatching { Vault.seal(it.key) }.getOrElse { ok = false; "" }).put("extra", it.extra).put("on", it.on) }).toString()).apply(); return ok }
    /** The ones to use, best first: the order of the list is the user's order of preference. */
    fun active() = all().filter { it.on && it.ready }
}
