package com.quillwise.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.KeyGenerator

class CryptoHelperTest {
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `encrypt and decrypt round-trip restores plaintext`() {
        val key = newKey()
        val secret = "AIzaTestAuthKey_Example_123456"
        val encrypted = AesGcmCipher.encrypt(secret, key)
        assertEquals(secret, AesGcmCipher.decrypt(encrypted, key))
    }

    @Test
    fun `each encryption uses a fresh random IV`() {
        val key = newKey()
        val first = AesGcmCipher.encrypt("same-secret", key)
        val second = AesGcmCipher.encrypt("same-secret", key)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `corrupted or truncated payload returns null safely`() {
        val key = newKey()
        val encrypted = AesGcmCipher.encrypt("secret", key)
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0xFF).toByte()
        assertNull(AesGcmCipher.decrypt(encrypted, key))
        assertNull(AesGcmCipher.decrypt(ByteArray(4), key))
    }
}
