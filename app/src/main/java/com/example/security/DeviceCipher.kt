package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-bound storage key. UI authentication is separate so background capture can continue. */
object DeviceCipher {
    private const val ALIAS = "eviddex-storage-v1"
    @Synchronized private fun key(create: Boolean = true): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS,null) as? SecretKey)?.let { return it }
        check(create) { "Device encryption key is unavailable; protected evidence was retained." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    fun encryptionCipher(aad:ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE,key());updateAAD(aad) }
    fun decryptionCipher(iv:ByteArray,aad:ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,iv));updateAAD(aad) }
    fun encrypt(bytes:ByteArray, aad:ByteArray=byteArrayOf()):ByteArray {
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());c.updateAAD(aad)
        return c.iv+c.doFinal(bytes)
    }
    fun decrypt(bytes:ByteArray, aad:ByteArray=byteArrayOf()):ByteArray {
        require(bytes.size>=28) { "Encrypted data is incomplete." }
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes.copyOfRange(0,12)));c.updateAAD(aad)
        return c.doFinal(bytes,12,bytes.size-12)
    }
}
