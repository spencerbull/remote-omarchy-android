package com.omarchy.gliff.transport

import android.content.Context
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

data class StoredSshKey(
    val id: String,
    val name: String,
    val publicKeyOpenSsh: String,
    val createdAtMs: Long,
)

/**
 * Manages Ed25519 / imported OpenSSH keys and TOFU `known_hosts` inside app-private storage.
 */
class SshKeyStore(context: Context) {
    private val dir = File(context.filesDir, "ssh_keys").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    val knownHostsFile = File(dir, "known_hosts").apply {
        if (!exists()) createNewFile()
    }

    fun listKeys(): List<StoredSshKey> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(indexFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        StoredSshKey(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            publicKeyOpenSsh = o.getString("publicKey"),
                            createdAtMs = o.optLong("createdAtMs", 0L),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun privateKeyBytes(id: String): ByteArray? {
        val f = privateKeyFile(id)
        return if (f.exists()) f.readBytes() else null
    }

    fun generateEd25519Key(name: String, comment: String = "gliff-android"): StoredSshKey {
        val (privPem, pubLine) = generateOpenSshEd25519(comment)

        val id = UUID.randomUUID().toString()
        val privFile = privateKeyFile(id)
        privFile.writeBytes(privPem.toByteArray(StandardCharsets.UTF_8))
        privFile.setReadable(false, false)
        privFile.setReadable(true, true)
        privFile.setWritable(false, false)
        privFile.setWritable(true, true)

        val entry = StoredSshKey(
            id = id,
            name = name.ifBlank { "Gliff Ed25519" },
            publicKeyOpenSsh = pubLine,
            createdAtMs = System.currentTimeMillis(),
        )
        saveIndex(listKeys() + entry)
        return entry
    }

    fun importPrivateKey(name: String, pemOrOpenSsh: String, passphrase: String? = null): StoredSshKey {
        val raw = (pemOrOpenSsh.trim() + "\n").toByteArray(StandardCharsets.UTF_8)
        val jsch = JSch()
        val kp = KeyPair.load(jsch, raw, null)
        try {
            if (kp.isEncrypted) {
                val ok = !passphrase.isNullOrEmpty() && kp.decrypt(passphrase)
                if (!ok) {
                    throw IllegalArgumentException("Key is encrypted; provide its passphrase or import an unencrypted key")
                }
            }
            val pubOut = ByteArrayOutputStream()
            kp.writePublicKey(pubOut, name.ifBlank { "gliff-imported" })

            // Store the original OpenSSH/PEM bytes (JSch KeyPairEd25519 cannot re-serialize via writePrivateKey).
            val bytesToStore = if (kp.isEncrypted) {
                val decrypted = ByteArrayOutputStream()
                kp.writePrivateKey(decrypted)
                decrypted.toByteArray()
            } else {
                raw
            }

            val id = UUID.randomUUID().toString()
            val privFile = privateKeyFile(id)
            privFile.writeBytes(bytesToStore)
            privFile.setReadable(false, false)
            privFile.setReadable(true, true)

            val entry = StoredSshKey(
                id = id,
                name = name.ifBlank { "Imported Key" },
                publicKeyOpenSsh = pubOut.toString("UTF-8").trim(),
                createdAtMs = System.currentTimeMillis(),
            )
            saveIndex(listKeys() + entry)
            return entry
        } finally {
            kp.dispose()
        }
    }

    fun deleteKey(id: String) {
        privateKeyFile(id).delete()
        saveIndex(listKeys().filterNot { it.id == id })
    }

    fun clearKnownHosts() {
        knownHostsFile.writeText("")
    }

    private fun privateKeyFile(id: String): File = File(dir, "$id.key")

    private fun saveIndex(keys: List<StoredSshKey>) {
        val arr = JSONArray()
        keys.forEach { k ->
            arr.put(
                JSONObject().apply {
                    put("id", k.id)
                    put("name", k.name)
                    put("publicKey", k.publicKeyOpenSsh)
                    put("createdAtMs", k.createdAtMs)
                }
            )
        }
        indexFile.writeText(arr.toString(2))
    }

    companion object {
        /**
         * Generate a standard OpenSSH v1 Ed25519 private key PEM and matching `authorized_keys`
         * public key line using BouncyCastle. Compatible with OpenSSH and JSch `addIdentity`.
         */
        fun generateOpenSshEd25519(comment: String = "gliff-android"): Pair<String, String> {
            val rng = SecureRandom()
            val gen = Ed25519KeyPairGenerator()
            gen.init(Ed25519KeyGenerationParameters(rng))
            val pair = gen.generateKeyPair()
            val priv = (pair.private as Ed25519PrivateKeyParameters).encoded // 32 bytes
            val pub = (pair.public as Ed25519PublicKeyParameters).encoded // 32 bytes
            val privPub64 = ByteArray(64).apply {
                System.arraycopy(priv, 0, this, 0, 32)
                System.arraycopy(pub, 0, this, 32, 32)
            }

            // Public key blob: string("ssh-ed25519") + string(pub[32])
            val pubBlob = ByteArrayOutputStream().apply {
                writeSshString("ssh-ed25519")
                writeSshBytes(pub)
            }.toByteArray()

            // Unencrypted private section (padded to 8-byte block boundary)
            val checkInt = rng.nextInt()
            val privSection = ByteArrayOutputStream().apply {
                writeU32Be(checkInt)
                writeU32Be(checkInt)
                writeSshString("ssh-ed25519")
                writeSshBytes(pub)
                writeSshBytes(privPub64)
                writeSshString(comment)
                var pad = 1
                while (size() % 8 != 0) {
                    write(pad++)
                }
            }.toByteArray()

            // Full OpenSSH v1 key container
            val container = ByteArrayOutputStream().apply {
                write("openssh-key-v1\u0000".toByteArray(StandardCharsets.US_ASCII))
                writeSshString("none") // ciphername
                writeSshString("none") // kdfname
                writeSshBytes(ByteArray(0)) // kdfoptions
                writeU32Be(1) // number of keys
                writeSshBytes(pubBlob)
                writeSshBytes(privSection)
            }.toByteArray()

            val b64 = Base64.getEncoder().encodeToString(container)
            val pem = buildString {
                appendLine("-----BEGIN OPENSSH PRIVATE KEY-----")
                var i = 0
                while (i < b64.length) {
                    appendLine(b64.substring(i, minOf(i + 70, b64.length)))
                    i += 70
                }
                appendLine("-----END OPENSSH PRIVATE KEY-----")
            }

            val pubB64 = Base64.getEncoder().encodeToString(pubBlob)
            val pubLine = "ssh-ed25519 $pubB64 $comment".trim()
            return pem to pubLine
        }

        private fun ByteArrayOutputStream.writeU32Be(v: Int) {
            write((v ushr 24) and 0xFF)
            write((v ushr 16) and 0xFF)
            write((v ushr 8) and 0xFF)
            write(v and 0xFF)
        }

        private fun ByteArrayOutputStream.writeSshBytes(b: ByteArray) {
            writeU32Be(b.size)
            write(b)
        }

        private fun ByteArrayOutputStream.writeSshString(s: String) {
            writeSshBytes(s.toByteArray(StandardCharsets.UTF_8))
        }
    }
}
