package com.unify.clipboard

import android.content.*
import android.graphics.*
import android.net.Uri
import com.unify.protocol.*
import java.io.ByteArrayOutputStream
import org.json.JSONObject

const val PNG = "image/png"
const val PNG_CAP = "clipboard.png"
const val MAX_IMAGE = 3 * 1024 * 1024
const val PIECE = 256 * 1024

data class ClipValue(val mime: String, val content: String) {
    val image
        get() = mime == PNG

    fun bytes() = if (image) decode(content) else content.toByteArray()

    fun eventFor(source: String, target: String, key: String, t: Long) =
        event(
            source,
            target,
            "clipboard.updated",
            obj("mimeType" to mime, "content" to content, "hash" to hash(content)),
            key,
            t,
        )
}

fun imageFromUri(ctx: Context, uri: Uri): ClipValue {
    require(uri.scheme == "content" && uri.authority != ImageProvider.AUTHORITY)
    val resolver = ctx.contentResolver
    val meta = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, meta) }
    require(
        meta.outWidth > 0 && meta.outHeight > 0 && meta.outMimeType?.startsWith("image/") == true
    )
    var sample = 1
    while (
        maxOf(meta.outWidth, meta.outHeight) / sample > 4096 ||
            (meta.outWidth.toLong() * meta.outHeight) / (sample.toLong() * sample) > 8_388_608
    ) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap =
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("Unreadable image")
    try {
        while (true) {
            if (
                bitmap.width <= 4096 &&
                    bitmap.height <= 4096 &&
                    bitmap.width.toLong() * bitmap.height <= 8_388_608
            ) {
                val bytes = ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                if (bytes.size() <= MAX_IMAGE) return ClipValue(PNG, b64(bytes.toByteArray()))
            }
            val smaller =
                Bitmap.createScaledBitmap(
                    bitmap,
                    maxOf(1, bitmap.width * 3 / 4),
                    maxOf(1, bitmap.height * 3 / 4),
                    true,
                )
            bitmap.recycle()
            bitmap = smaller
        }
    } finally {
        bitmap.recycle()
    }
}

fun verifyImage(bytes: ByteArray) {
    require(bytes.size in 1..MAX_IMAGE)
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    require(
        opts.outMimeType == PNG &&
            opts.outWidth in 1..4096 &&
            opts.outHeight in 1..4096 &&
            opts.outWidth * opts.outHeight <= 8_388_608
    )
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Invalid PNG")
    bitmap.recycle()
}

fun imageParts(e: JSONObject): Sequence<JSONObject> = sequence {
    val payload = e.getJSONObject("payload")
    val data = payload.getString("content")
    val total = (data.length + PIECE - 1) / PIECE
    require(total in 1..16)
    for (i in 0 until total) {
        yield(
            event(
                e.getString("sourceDeviceId"),
                e.getString("targetDeviceId"),
                "clipboard.image",
                obj(
                    "index" to i,
                    "total" to total,
                    "clipId" to e.getString("id"),
                    "hash" to payload.getString("hash"),
                    "data" to data.substring(i * PIECE, minOf((i + 1) * PIECE, data.length)),
                ),
                time = e.getLong("timestamp"),
            )
        )
    }
}

class PictureAssembly {
    private var data = StringBuilder()
    private var key = ""
    private var digest = ""
    private var time = 0L
    private var count = 0
    private var next = 0

    fun reset() {
        data = StringBuilder()
        next = 0
        time = 0
        key = ""
    }

    fun expire() {
        if (time > 0 && now() - time >= 60000) reset()
    }

    fun part(e: JSONObject): JSONObject? {
        expire()
        val p = e.getJSONObject("payload")
        val id = p.getString("clipId")
        val index = p.getInt("index")
        val total = p.getInt("total")
        val s = p.getString("data")
        val sha = p.getString("hash")
        val t = e.getLong("timestamp")
        require(
            java.util.UUID.fromString(id).toString() == id &&
                sha.length == 44 &&
                t in (now() - 59999)..(now() + 10000)
        )
        require(
            total in 1..16 &&
                index in 0 until total &&
                s.length in 1..PIECE &&
                s.all { it.code < 128 }
        )
        if (index == 0) {
            reset()
            key = id
            digest = sha
            time = t
            count = total
        }
        require(id == key && time == t && digest == sha && count == total && index == next)
        data.append(s)
        next++
        if (next < count) return null
        val content = data.toString()
        reset()
        return event(
            e.getString("sourceDeviceId"),
            e.getString("targetDeviceId"),
            "clipboard.updated",
            obj("mimeType" to PNG, "content" to content, "hash" to sha),
            id,
            t,
        )
    }
}
