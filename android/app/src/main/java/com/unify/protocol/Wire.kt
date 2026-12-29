package com.unify.protocol

import java.security.MessageDigest
import java.util.*
import org.json.JSONObject

fun now() = System.currentTimeMillis()

fun uid() = UUID.randomUUID().toString()

fun b64(v: ByteArray): String = Base64.getEncoder().encodeToString(v)

fun decode(v: String): ByteArray = Base64.getDecoder().decode(v)

fun hash(text: String) = b64(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

fun obj(vararg pairs: Pair<String, Any?>) =
    JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

fun event(
    source: String,
    target: String,
    kind: String,
    payload: JSONObject,
    id: String = uid(),
    time: Long = now(),
) =
    obj(
        "sourceDeviceId" to source,
        "targetDeviceId" to target,
        "type" to kind,
        "payload" to payload,
        "id" to id,
        "timestamp" to time,
        "version" to 1,
    )

fun valid(e: JSONObject, source: String, target: String, time: Long = now()) =
    runCatching {
            e.getInt("version") == 1 &&
                e.getString("sourceDeviceId") == source &&
                e.getString("targetDeviceId") == target &&
                e.getLong("timestamp") in (time - 89999)..(time + 15000) &&
                e.getString("type").length <= 64 &&
                e.optJSONObject("payload") != null &&
                UUID.fromString(e.getString("id")).toString() == e.getString("id")
        }
        .getOrDefault(false)

private val sensitive =
    Regex(
        """(?i)(\b\d{4,8}\b|pass(word|code)|one.time|verification|otp\b|private key|bearer |api[_ -]?key|secret|token|[a-z0-9_+/=-]{32,})"""
    )

fun allowed(text: String, filter: Boolean = true): Boolean {
    val bytes = text.toByteArray().size
    if (text.isBlank() || bytes > 65536 || '\u0000' in text) return false
    val password =
        bytes in 8..128 &&
            text.none { it.isWhitespace() } &&
            !text.startsWith("https://") &&
            !text.startsWith("http://") &&
            text.any { it.isLetter() } &&
            text.any { it.isDigit() }
    return !filter || (!password && !sensitive.containsMatchIn(text))
}

class ClipClock {
    private var stamp = 0L
    private var last = ""
    private var key = ""

    fun accept(t: Long, id: String, text: String): Boolean {
        if (t !in (now() - 60000)..(now() + 10000) || t < stamp || t == stamp && id <= key)
            return false
        val digest = hash(text)
        if (last == digest && t - stamp < 3000) return false
        stamp = t
        last = digest
        key = id
        return true
    }
}

fun backoff(n: Int) = 1000L * (1L shl n.coerceIn(0, 5)) + kotlin.random.Random.nextLong(900)
