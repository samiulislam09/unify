package com.unify.clipboard

import android.content.*
import android.security.keystore.*
import android.util.AtomicFile
import com.unify.protocol.*
import java.io.File
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow

data class SavedClip(
    val id: String,
    val pinned: Boolean,
    val time: Long,
    val text: String,
    val thumbnail: android.graphics.Bitmap?,
)

class Vault(ctx: Context) {
    private val root = File(ctx.noBackupFilesDir, "clipboard-v1").apply { mkdirs() }

    private fun marker(id: String) = File(root, file(id).nameWithoutExtension + ".pin")

    @Synchronized
    fun pin(id: String) {
        check(file(id).exists())
        val m = marker(id)
        if (m.exists()) check(m.delete())
        else {
            check(entries().count { marker(it.nameWithoutExtension).exists() } < 20)
            check(m.createNewFile())
        }
        revision.value++
    }

    private val alias = "unify.clipboard.v1"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                alias,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build()
                    )
                }
                .generateKey()
    }
    val revision = MutableStateFlow(0)

    private fun entries() =
        root
            .listFiles()
            .orEmpty()
            .filter { it.name.endsWith(".clip") }
            .sortedByDescending { it.lastModified() }

    private fun file(id: String): File {
        require(java.util.UUID.fromString(id).toString() == id)
        return File(root, "$id.clip")
    }

    @Synchronized
    fun save(value: ClipValue) {
        if (!value.image && !allowed(value.content, true)) return
        val id = uid()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray())
        val encrypted = cipher.doFinal(byteArrayOf(if (value.image) 1 else 0) + value.bytes())
        val holder = AtomicFile(file(id))
        val out = holder.startWrite()
        try {
            out.write(cipher.iv)
            out.write(encrypted)
            holder.finishWrite(out)
        } catch (e: Exception) {
            holder.failWrite(out)
            throw e
        }
        entries()
            .filterNot { marker(it.nameWithoutExtension).exists() }
            .drop(20)
            .forEach { it.delete() }
        revision.value++
    }

    @Synchronized
    fun load(id: String): ClipValue {
        val f = file(id)
        require(f.length() in 29L..(MAX_IMAGE + 29).toLong())
        val data = AtomicFile(f).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(id.toByteArray())
        val plain = cipher.doFinal(data, 12, data.size - 12)
        return if (plain[0].toInt() == 1) ClipValue(PNG, b64(plain.copyOfRange(1, plain.size)))
        else ClipValue("text/plain", String(plain, 1, plain.size - 1, Charsets.UTF_8))
    }

    @Synchronized
    fun list(previous: List<SavedClip> = emptyList()): List<SavedClip> =
        entries()
            .sortedByDescending { marker(it.nameWithoutExtension).exists() }
            .take(40)
            .map { f ->
                val id = f.nameWithoutExtension
                previous
                    .firstOrNull { it.id == id }
                    ?.let {
                        return@map it.copy(pinned = marker(id).exists())
                    }
                val value = load(id)
                val thumb =
                    if (value.image) {
                        val bytes = value.bytes()
                        val bounds =
                            android.graphics.BitmapFactory.Options().apply {
                                inJustDecodeBounds = true
                            }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        bounds.inJustDecodeBounds = false
                        bounds.inSampleSize = 1
                        while (
                            maxOf(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize > 192
                        ) bounds.inSampleSize *= 2
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    } else null
                SavedClip(
                    id,
                    marker(id).exists(),
                    f.lastModified(),
                    if (value.image) "Image" else value.content,
                    thumb,
                )
            }

    @Synchronized
    fun remove(id: String? = null) {
        if (id == null) {
            root.listFiles().orEmpty().forEach { check(it.delete()) }
        } else {
            AtomicFile(file(id)).delete()
            marker(id).delete()
        }
        revision.value++
    }
}
