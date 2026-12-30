package ev.iptv.box.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ev.iptv.box.link.Store
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One secret in a file, closed with a key that never leaves the box's key store. Gone when the app is removed. */
class Vault(context: Context, private val name: String) : Store {
    private val file = File(context.noBackupFilesDir, name)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS + name, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS + name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /** Empty removes it. Throws when it could not be kept. */
    override fun write(text: String) {
        if (text.isEmpty()) { file.delete(); return }
        val c = Cipher.getInstance(HOW).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val part = File(file.path + ".part")
        part.writeBytes(byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(text.toByteArray()))
        if (!part.renameTo(file)) throw IOException("not kept")
    }

    /** The secret and its key. */
    fun drop() { if (file.delete()) try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS + name) } catch (_: Exception) {} }

    /** Empty also when it cannot be opened now. */
    override fun read(): String = if (!file.exists()) "" else try {
        val b = file.readBytes()
        val n = b[0].toInt()
        String(Cipher.getInstance(HOW).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n)) }.doFinal(b, 1 + n, b.size - 1 - n))
    } catch (_: IOException) { "" } catch (_: GeneralSecurityException) { "" } catch (_: RuntimeException) { "" }

    private companion object { const val ALIAS = "vault-"; const val HOW = "AES/GCM/NoPadding" }
}
