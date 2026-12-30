package com.babymoni.bed

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class EncryptedSetting(
    context: Context, file: String, private val name: String, private val alias: String
) {
    private val preferences = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null)
        if (existing is SecretKey) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun read(): String? {
        val stored = preferences.getString(name, null) ?: return null
        val bytes = Base64.getUrlDecoder().decode(stored)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val decrypted = cipher.doFinal(bytes, 12, bytes.size - 12)
        return decrypted.toString(Charsets.UTF_8)
    }

    fun write(value: String?) {
        val edit = preferences.edit()
        if (value == null) {
            edit.remove(name)
        } else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val payload = value.toByteArray(Charsets.UTF_8)
            edit.putString(name, Base64.getUrlEncoder().withoutPadding().encodeToString(cipher.iv + cipher.doFinal(payload)))
        }
        check(edit.commit())
    }
}
