package app.yingyin.player

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 用 Android Keystore 里的 AES-GCM 密钥加密本机敏感值；密钥不出 TEE/StrongBox。
 *  Android 6.0 以下没有 KeyGenParameterSpec，退回应用私有目录的 Base64 存放（仅老设备）。 */
object SecretBox {
    private const val ALIAS = "yingyin_server_pw_v1"
    private const val PREFIX_ENC = "enc:"
    private const val PREFIX_OLD = "b64:"

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        if (Build.VERSION.SDK_INT < 23) return PREFIX_OLD + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            PREFIX_ENC + Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        } catch (_: Exception) {
            PREFIX_OLD + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP)
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            when {
                stored.startsWith(PREFIX_ENC) && Build.VERSION.SDK_INT >= 23 -> {
                    val all = Base64.decode(stored.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
                    if (all.size <= 12) return ""
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all.copyOfRange(0, 12)))
                    String(cipher.doFinal(all.copyOfRange(12, all.size)))
                }
                stored.startsWith(PREFIX_OLD) -> String(Base64.decode(stored.removePrefix(PREFIX_OLD), Base64.NO_WRAP))
                else -> stored // 兼容旧版本的明文
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }
}
