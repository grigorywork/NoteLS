package com.notessync.app.security.biometrics

import com.notessync.app.i18n.uiText

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** These are per-device runtime authentication keys, unrelated to APK signing. All disk/Keystore work is on IO. */
class AndroidNotebookBiometricVault internal constructor(context: Context) : NotebookBiometricVault {
    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("notebook_biometrics", Context.MODE_PRIVATE) }
    private val writes = Mutex()
    private val _bindings = MutableStateFlow<Map<String, String>>(emptyMap())
    override val bindings = _bindings.asStateFlow()
    private var loaded = false
    private val records = mutableMapOf<String, Record>()
    private val pendingEnrollments = mutableMapOf<String, String>()
    private val json = Json { ignoreUnknownKeys = true }
    private val keys: KeyStore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Serializable private data class Record(val alias: String, val tag: String, val iv: String, val data: String)

    override suspend fun load(): Unit = withContext(Dispatchers.IO) {
        writes.withLock {
            if (loaded || prefs.all.isEmpty()) return@withLock
            runCatching { load(keys) }
        }
    }

    private fun load(store: KeyStore) {
        if (loaded) return
        val saved = prefs.all
        val valid = saved.mapNotNull { (id, raw) ->
            val record = (raw as? String)?.takeIf { it.length <= 4096 }
                ?.let { runCatching { json.decodeFromString<Record>(it) }.getOrNull() }
            if (record != null && SAFE_ALIAS.matches(record.alias) && store.containsAlias(record.alias)) id to record
            else null
        }.toMap()
        val invalid = saved.keys - valid.keys
        if (invalid.isNotEmpty()) prefs.edit().apply { invalid.forEach { remove(it) } }.apply()
        // Remove keys left by a process dying during enrollment before this instance issues challenges.
        val referenced = valid.values.mapTo(hashSetOf()) { it.alias }
        runCatching {
            store.aliases().toList().filter { it !in referenced }.forEach { deleteKey(it, store) }
        }
        records.putAll(valid)
        loaded = true
        publish()
    }

    override suspend fun prepare(binding: NotebookBiometricBinding, enroll: Boolean): BiometricChallenge = withContext(Dispatchers.IO) {
        writes.withLock {
            val store = keys
            load(store)
            if (enroll) {
                val alias = PREFIX + UUID.randomUUID()
                try {
                    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                    generator.init(keySpec(alias))
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, generator.generateKey())
                    pendingEnrollments.put(binding.syncId, alias)?.let { deleteKey(it, store) }
                    BiometricChallenge(binding, true, cipher, alias)
                } catch (error: Exception) { deleteKey(alias, store); throw error }
            } else {
                val record = records[binding.syncId] ?: error(uiText("Биометрия не включена"))
                check(record.tag == binding.credentialTag && SAFE_ALIAS.matches(record.alias))
                val iv = decode(record.iv)
                val data = decode(record.data)
                val key = store.getKey(record.alias, null) as? SecretKey
                if (key == null || iv?.size != 12 || data == null || data.size !in 16..128) {
                    remove(binding.syncId, store)
                    error(uiText("Биометрия не включена"))
                }
                try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    BiometricChallenge(binding, false, cipher, record.alias, data)
                } catch (error: KeyPermanentlyInvalidatedException) { remove(binding.syncId, store); throw error }
            }
        }
    }

    override suspend fun verify(challenge: BiometricChallenge, cipher: Cipher): Boolean = withContext(Dispatchers.IO) {
        writes.withLock {
            if (!challenge.consume(cipher)) return@withLock false
            val id = challenge.binding.syncId
            val tag = challenge.binding.credentialTag
            if (challenge.enroll) {
                if (pendingEnrollments[id] != challenge.alias) return@withLock false
                // Android Keystore submits GCM AAD to the operation, so the prompt must authorize it first.
                cipher.updateAAD(tag.toByteArray(Charsets.UTF_8))
                val data = cipher.doFinal(MARKER)
                val record = Record(challenge.alias, tag, encode(cipher.iv), encode(data))
                check(prefs.edit().putString(id, json.encodeToString(Record.serializer(), record)).commit())
                val old = records.put(id, record)
                pendingEnrollments.remove(id)
                publish()
                if (old != null) runCatching { deleteKey(old.alias, keys) }
                true
            } else {
                val record = records[id]
                if (record == null || record.alias != challenge.alias || record.tag != tag) return@withLock false
                try {
                    cipher.updateAAD(tag.toByteArray(Charsets.UTF_8))
                    MessageDigest.isEqual(MARKER, cipher.doFinal(challenge.ciphertext))
                } catch (error: AEADBadTagException) { remove(id, keys); throw error }
            }
        }
    }

    override suspend fun authorizeCurrent(challenge: BiometricChallenge, authorize: () -> Boolean): Boolean =
        writes.withLock {
            val record = records[challenge.binding.syncId] ?: return@withLock false
            record.alias == challenge.alias && record.tag == challenge.binding.credentialTag && authorize()
        }

    override suspend fun discard(challenge: BiometricChallenge): Unit = withContext(Dispatchers.IO) {
        if (challenge.enroll) writes.withLock {
            val id = challenge.binding.syncId
            if (pendingEnrollments[id] == challenge.alias) pendingEnrollments.remove(id)
            if (records[id]?.alias == challenge.alias) remove(id, keys)
            else deleteKey(challenge.alias, keys)
        }
    }

    override suspend fun revoke(syncId: String) = withContext(Dispatchers.IO) {
        writes.withLock {
            val store = keys
            load(store)
            pendingEnrollments.remove(syncId)?.let { deleteKey(it, store) }
            remove(syncId, store)
        }
    }

    private fun remove(id: String, store: KeyStore) {
        val record = records[id] ?: return
        check(prefs.edit().remove(id).commit())
        records.remove(id); publish()
        deleteKey(record.alias, store)
    }

    private fun deleteKey(alias: String, store: KeyStore) {
        if (SAFE_ALIAS.matches(alias)) runCatching { store.deleteEntry(alias) }
    }

    private fun publish() { _bindings.value = records.mapValues { it.value.tag } }
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(value: String): ByteArray? = try { Base64.decode(value, Base64.NO_WRAP) }
        catch (_: IllegalArgumentException) { null }
    internal fun keySpec(alias: String): KeyGenParameterSpec {
        require(SAFE_ALIAS.matches(alias))
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        else {
            @Suppress("DEPRECATION") // Required for per-use fingerprint authentication on Android26–29.
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        return builder.build()
    }
    companion object {
        @Volatile private var instance: AndroidNotebookBiometricVault? = null

        fun get(context: Context): AndroidNotebookBiometricVault = instance ?: synchronized(this) {
            instance ?: AndroidNotebookBiometricVault(context).also { instance = it }
        }

        private const val PREFIX = "notels.biometric."
        private val SAFE_ALIAS = Regex("notels\\.biometric\\.[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val MARKER = "NoteLS notebook biometric permission v1".toByteArray(Charsets.UTF_8)
    }
}
