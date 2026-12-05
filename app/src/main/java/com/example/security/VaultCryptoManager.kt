package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

class VaultCryptoManager(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "lombang_vault_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SIZE = 12
        private const val CHUNK_SIZE = 64 * 1024 // 64 KB authenticated chunks
    }

    val vaultDir: File
        get() = File(context.filesDir, "vault").apply { if (!exists()) mkdirs() }

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hashPin(pin: String, saltBase64: String): String {
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val spec = PBEKeySpec(pin.toCharArray(), salt, 65536, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val encoded = factory.generateSecret(spec).encoded
        return Base64.encodeToString(encoded, Base64.NO_WRAP)
    }

    fun verifyPin(pin: String, storedHash: String?, storedSalt: String?): Boolean {
        if (storedHash.isNullOrBlank() || storedSalt.isNullOrBlank()) return false
        return hashPin(pin, storedSalt) == storedHash
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        keyStore.getKey(KEY_ALIAS, null)?.let { return it as SecretKey }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    /**
     * Encrypts an input stream into chunked AES-256-GCM blocks so large videos/audio
     * can be encrypted safely without OOM.
     * Format per chunk: [4-byte big-endian ciphertext length][12-byte IV][ciphertext+tag]
     */
    fun encryptStreamToVault(input: InputStream, encryptedFileName: String): Long {
        val targetFile = File(vaultDir, encryptedFileName)
        val key = getOrCreateMasterKey()
        val buffer = ByteArray(CHUNK_SIZE)
        var totalPlainBytes = 0L

        targetFile.outputStream().buffered().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                totalPlainBytes += read
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val encrypted = cipher.doFinal(buffer, 0, read)
                writeInt(out, encrypted.size)
                out.write(iv)
                out.write(encrypted)
            }
        }
        return totalPlainBytes
    }

    fun decryptVaultFile(encryptedFileName: String, output: OutputStream) {
        val sourceFile = File(vaultDir, encryptedFileName)
        if (!sourceFile.exists()) return
        val key = getOrCreateMasterKey()

        sourceFile.inputStream().buffered().use { inp ->
            while (true) {
                val len = readInt(inp) ?: break
                val iv = ByteArray(IV_SIZE)
                if (readFully(inp, iv) < IV_SIZE) break
                val cipherBytes = ByteArray(len)
                if (readFully(inp, cipherBytes) < len) break
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                val plain = cipher.doFinal(cipherBytes)
                output.write(plain)
            }
            output.flush()
        }
    }

    fun decryptToTempCacheFile(encryptedFileName: String, displayName: String): File {
        val tempDir = File(context.cacheDir, "vault_preview").apply { if (!exists()) mkdirs() }
        val outFile = File(tempDir, displayName)
        outFile.outputStream().use { out ->
            decryptVaultFile(encryptedFileName, out)
        }
        return outFile
    }

    fun deleteEncryptedFile(encryptedFileName: String) {
        File(vaultDir, encryptedFileName).delete()
    }

    fun isBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(context)
        val result = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun showBiometricPrompt(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .build()
        prompt.authenticate(info)
    }

    private fun writeInt(out: OutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun readInt(inp: InputStream): Int? {
        val b0 = inp.read()
        if (b0 == -1) return null
        val b1 = inp.read()
        val b2 = inp.read()
        val b3 = inp.read()
        if (b1 == -1 || b2 == -1 || b3 == -1) return null
        return ((b0 and 0xFF) shl 24) or
            ((b1 and 0xFF) shl 16) or
            ((b2 and 0xFF) shl 8) or
            (b3 and 0xFF)
    }

    private fun readFully(inp: InputStream, dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val read = inp.read(dest, offset, dest.size - offset)
            if (read == -1) break
            offset += read
        }
        return offset
    }
}
