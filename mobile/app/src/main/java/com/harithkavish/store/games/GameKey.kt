package com.harithkavish.store.games

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The GitHub key that opens the game archive: read-only, and for that one repository. It is
 * stored sealed with a key that never leaves the phone's own keystore, and never leaves the
 * phone in a backup (allowBackup is off).
 */
object GameKey {

    interface Box {
        fun seal(text: String): String
        fun unseal(sealed: String): String
    }

    /** Replaced by tests: there is no keystore off a phone. */
    internal var box: Box = KeystoreBox

    private const val SEALED = "sealed"

    private fun prefs(context: Context) = context.getSharedPreferences("game_archive", Context.MODE_PRIVATE)

    /** Null when there is none, or when the phone can no longer unseal it (a restored phone, say). */
    fun read(context: Context): String? =
        prefs(context).getString(SEALED, null)?.let { runCatching { box.unseal(it) }.getOrNull() }

    /** Throws when the phone's keystore does not work. */
    fun keep(context: Context, key: String) {
        val sealed = box.seal(key)
        prefs(context).edit { putString(SEALED, sealed) }
    }

    fun forget(context: Context) = prefs(context).edit { remove(SEALED) }

    /**
     * The key in what was copied, or null. Only GitHub's fine-grained kind: the older kind
     * ("ghp_…") cannot be limited to one repository.
     */
    fun find(copied: CharSequence?): String? = copied?.let { Regex("github_pat_[A-Za-z0-9_]{20,}").find(it)?.value }

    private object KeystoreBox : Box {
        private const val STORE = "AndroidKeyStore"
        private const val ALIAS = "game_archive"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128

        private fun secret(): SecretKey {
            val store = KeyStore.getInstance(STORE).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
        }

        override fun seal(text: String): String {
            val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
            return listOf(cipher.iv, cipher.doFinal(text.toByteArray()))
                .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        }

        override fun unseal(sealed: String): String {
            val (iv, body) = sealed.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(TAG_BITS, iv)) }
            return String(cipher.doFinal(body))
        }
    }
}
