package com.github.gbandszxc.lunariafiles.data.persistence

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class KeystoreCredentialCipher(
    private val keyAlias: String,
    private val label: String,
) {
    private val key: SecretKey by lazy(::loadOrCreateKey)

    fun encrypt(owner: String, value: String): String = credentialOperation("无法加密 $label") {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(owner.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv.also { check(it.size == IV_SIZE_BYTES) }
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        "$FORMAT_VERSION:${iv.encodeBase64()}:${ciphertext.encodeBase64()}"
    }

    fun decrypt(owner: String, encrypted: String): String = credentialOperation("无法解密 $label") {
        val parts = encrypted.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == FORMAT_VERSION)
        val iv = parts[1].decodeBase64().also { require(it.size == IV_SIZE_BYTES) }
        val ciphertext = parts[2].decodeBase64().also { require(it.size >= TAG_SIZE_BITS / Byte.SIZE_BITS) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
        cipher.updateAAD(owner.toByteArray(Charsets.UTF_8))
        cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    }

    private fun loadOrCreateKey(): SecretKey = synchronized(KeystoreCredentialCipher::class.java) {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        keyAlias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setKeySize(KEY_SIZE_BITS)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .build(),
                )
            }
            .generateKey()
    }

    private fun ByteArray.encodeBase64(): String = Base64.encodeToString(this, Base64.NO_WRAP)

    private fun String.decodeBase64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)

    private inline fun <T> credentialOperation(message: String, block: () -> T): T = try {
        block()
    } catch (error: Exception) {
        throw IllegalStateException(message, error)
    }

    private companion object {
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION = "v1"
        const val KEY_SIZE_BITS = 256
        const val TAG_SIZE_BITS = 128
        const val IV_SIZE_BYTES = 12
    }
}
