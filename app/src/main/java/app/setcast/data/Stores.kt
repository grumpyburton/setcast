package app.setcast.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
private val writer = Executors.newSingleThreadExecutor()

/** A small observable value saved as JSON. Writes are atomic and ordered. */
class JsonStore<T>(file: File, private val serializer: KSerializer<T>, default: T) {
    private val atomic = AtomicFile(file)
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(serializer, atomic.readFully().decodeToString()) }.getOrDefault(default)
    )
    val flow: StateFlow<T> = state.asStateFlow()
    val value: T get() = state.value

    @Synchronized
    fun update(block: (T) -> T) {
        val next = block(state.value)
        if (next == state.value) return
        state.value = next
        writer.execute {
            val out = atomic.startWrite()
            try {
                out.write(json.encodeToString(serializer, next).encodeToByteArray())
                atomic.finishWrite(out)
            } catch (_: Exception) {
                atomic.failWrite(out)
            }
        }
    }
}

@Serializable
private data class SecretFile(val entries: Map<String, String> = emptyMap())

/** Stream keys and passwords, encrypted with a key that never leaves the Android Keystore. */
class SecretStore(context: Context) {
    private val store = JsonStore(File(context.filesDir, "secrets.json"), SecretFile.serializer(), SecretFile())

    /** Ids that have a stored value, so the UI can show "key saved" without decrypting. */
    val flow: StateFlow<Set<String>> get() = ids
    private val ids = MutableStateFlow(store.value.entries.keys)

    fun streamKey(serverId: String): String = get("key:$serverId")
    fun password(serverId: String): String = get("pw:$serverId")
    fun setStreamKey(serverId: String, value: String) = put("key:$serverId", value.trim())
    fun setPassword(serverId: String, value: String) = put("pw:$serverId", value)
    fun forget(serverId: String) { setStreamKey(serverId, ""); setPassword(serverId, "") }

    private fun put(name: String, value: String) {
        store.update {
            it.copy(entries = if (value.isEmpty()) it.entries - name else it.entries + (name to encrypt(value)))
        }
        ids.value = store.value.entries.keys
    }

    private fun get(name: String): String =
        store.value.entries[name]?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty()

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private fun encrypt(value: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        return Base64.encodeToString(c.iv + c.doFinal(value.encodeToByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val raw = Base64.decode(value, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, raw, 0, 12))
        return c.doFinal(raw, 12, raw.size - 12).decodeToString()
    }

    private companion object {
        const val ALIAS = "setcast-secrets"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

fun settingsStore(context: Context) =
    JsonStore(File(context.filesDir, "settings.json"), Settings.serializer(), Settings())

fun setsStore(context: Context) =
    JsonStore(File(context.filesDir, "sets.json"), ListSerializer(SetEntry.serializer()), emptyList())
