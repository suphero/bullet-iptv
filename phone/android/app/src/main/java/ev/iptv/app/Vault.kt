package ev.iptv.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One secret in a file, closed with a key that never leaves the device's key store. Gone when the app is removed. */
class Vault(context: Context, name: String = "box") {
    private val file = File(context.noBackupFilesDir, name)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /** Null empties it. */
    fun put(secret: ByteArray?) {
        if (secret == null) { file.delete(); return }
        try {
            val c = Cipher.getInstance(HOW).apply { init(Cipher.ENCRYPT_MODE, key()) }
            val part = File(file.path + ".part")
            part.writeBytes(byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(secret))
            if (!part.renameTo(file)) throw IOException()
        } catch (e: GeneralSecurityException) { MainActivity.note("APP vault put failed") } catch (e: IOException) { MainActivity.note("APP vault put failed") }
    }

    fun get(): ByteArray? = try {
        val b = file.readBytes()
        val n = b[0].toInt()
        Cipher.getInstance(HOW).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n)) }.doFinal(b, 1 + n, b.size - 1 - n)
    } catch (_: IOException) { null } catch (_: GeneralSecurityException) { null } catch (_: RuntimeException) { null }

    private companion object { const val ALIAS = "vault"; const val HOW = "AES/GCM/NoPadding" }
}
