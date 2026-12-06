package com.notessync.desktop

import com.sun.jna.Platform
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun desktopSecretCipher(directory: Path, purpose: String): PeerCipher =
    if (Platform.isLinux()) LinuxDataProtection(directory, purpose) else WindowsDataProtection

internal fun desktopSecretFile(directory: Path, name: String): Path =
    directory.resolve("$name.${if (Platform.isLinux()) "enc" else "dpapi"}")

/** Encrypt local files with a key stored in the user's Secret Service collection. */
internal class LinuxDataProtection(directory: Path, private val purpose: String) : PeerCipher {
    private val secretTool = Path.of("/usr/bin/secret-tool")
    private val sessionBus = Path.of("/usr/bin/gdbus")
    private val canonicalDirectory = runCatching { directory.toRealPath() }
        .getOrElse { directory.toAbsolutePath().normalize() }
    private val profile = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(canonicalDirectory.toString().toByteArray(Charsets.UTF_8)))
    private val attributes = listOf("application", "com.notessync.desktop", "profile", profile, "purpose", purpose)
    private val context = "$profile:$purpose".toByteArray(Charsets.UTF_8)
    private val encryptedFile = desktopSecretFile(directory, purpose)

    override val available: Boolean
        get() = Files.isExecutable(secretTool) && Files.isExecutable(sessionBus) && runCatching {
            runCommand(listOf(sessionBus.toString(), "call", "--session", "--dest", "org.freedesktop.secrets",
                "--object-path", "/org/freedesktop/secrets", "--method",
                "org.freedesktop.Secret.Service.ReadAlias", "default")).first == 0
        }.getOrDefault(false)

    override fun encrypt(bytes: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        return byteArrayOf(FORMAT) + nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(bytes)
    }

    override fun decrypt(bytes: ByteArray): ByteArray {
        require(bytes.size >= 1 + NONCE_BYTES + TAG_BYTES && bytes[0] == FORMAT)
        val nonce = bytes.copyOfRange(1, 1 + NONCE_BYTES)
        return cipher(Cipher.DECRYPT_MODE, nonce).doFinal(bytes, 1 + NONCE_BYTES, bytes.size - 1 - NONCE_BYTES)
    }

    private fun cipher(mode: Int, nonce: ByteArray): Cipher {
        val key = key(create = mode == Cipher.ENCRYPT_MODE)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
                updateAAD(context)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun key(create: Boolean): ByteArray = synchronized(keyLock) {
        val (status, output) = runCommand(listOf(secretTool.toString(), "lookup") + attributes)
        try {
            if (status == 0) {
                // secret-tool writes the secret followed by an optional line ending.
                val encoded = output.copyOf(output.indexOfLast { it.toInt() !in 10..13 } + 1)
                try {
                    return@synchronized Base64.getDecoder().decode(encoded).also { require(it.size == KEY_BYTES) }
                } finally {
                    encoded.fill(0)
                }
            }
            check(create && Files.notExists(encryptedFile, NOFOLLOW_LINKS) && status == 1 && output.isEmpty()) {
                "NoteLS encryption key is unavailable"
            }
        } finally {
            output.fill(0)
        }
        val generated = ByteArray(KEY_BYTES).also(random::nextBytes)
        val encoded = Base64.getEncoder().encode(generated)
        try {
            val saved = runCommand(listOf(secretTool.toString(), "store", "--label=NoteLS encryption key") + attributes, encoded)
            check(saved.first == 0) { "Could not store the NoteLS encryption key" }
            generated
        } catch (failure: Exception) {
            generated.fill(0)
            throw failure
        } finally {
            encoded.fill(0)
        }
    }

    private fun runCommand(arguments: List<String>, input: ByteArray? = null): Pair<Int, ByteArray> {
        val process = ProcessBuilder(arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            process.outputStream.use { pipe -> if (input != null) pipe.write(input) }
            check(process.waitFor(15, TimeUnit.SECONDS)) { "Secret Service did not respond" }
            val output = process.inputStream.use { it.readNBytes(257) }
            require(output.size <= 256)
            return process.exitValue() to output
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private companion object {
        const val FORMAT: Byte = 1
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BYTES = 16
        val keyLock = Any()
        val random = SecureRandom()
    }
}
