package dev.finnly.engine

import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** A key made from a password. Making one is slow on purpose, so guessing passwords is slow too. */
class BackupKey(val bytes: ByteArray, val salt: ByteArray, val rounds: Int) {
    companion object {
        const val ROUNDS = 600_000
        fun from(password: String, salt: ByteArray = random(16), rounds: Int = ROUNDS): BackupKey {
            val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
            return try { BackupKey(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, salt, rounds) } finally { spec.clearPassword() }
        }
    }
}

private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

/** Encrypted text (AES-256-GCM). It can't be read without the password, and any change to the file is noticed. */
object Sealed {
    private const val FORMAT = "finly-encrypted-backup"
    private fun cipher(mode: Int, key: BackupKey, iv: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key.bytes, "AES"), GCMParameterSpec(128, iv)); updateAAD(FORMAT.toByteArray())
    }

    fun close(text: String, key: BackupKey): String {
        val iv = random(12); val b = Base64.getEncoder()
        return JSONObject().put("format", FORMAT).put("version", 1).put("rounds", key.rounds).put("salt", b.encodeToString(key.salt)).put("iv", b.encodeToString(iv))
            .put("data", b.encodeToString(cipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(text.toByteArray()))).toString()
    }

    fun isSealed(text: String) = try { JSONObject(text).optString("format") == FORMAT } catch (e: JSONException) { false }

    /** The text and the key that opened it, or null for a wrong password or a damaged file. */
    fun open(sealed: String, password: String): Pair<String, BackupKey>? = try {
        val o = JSONObject(sealed); val b = Base64.getDecoder(); val rounds = o.getInt("rounds")
        if (o.getString("format") != FORMAT || o.getInt("version") != 1 || rounds !in 1..5_000_000) null else {
            val key = BackupKey.from(password, b.decode(o.getString("salt")), rounds)
            cipher(Cipher.DECRYPT_MODE, key, b.decode(o.getString("iv"))).doFinal(b.decode(o.getString("data"))).decodeToString() to key
        }
    } catch (e: JSONException) { null } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null }
}
