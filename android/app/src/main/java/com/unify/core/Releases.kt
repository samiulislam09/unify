package com.unify.core

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

const val RELEASES = "https://github.com/samiulislam09/unify/releases"

fun newerVersion(tag: String, installed: String): Boolean {
    fun parse(v: String): List<Int>? {
        if (!Regex("""v?\d{1,6}\.\d{1,6}\.\d{1,6}""").matches(v)) return null
        return v.removePrefix("v").split(".").map { it.toInt() }
    }
    val a = parse(tag) ?: return false
    val b = parse(installed) ?: return false
    return a.indices.firstOrNull { a[it] != b[it] }?.let { a[it] > b[it] } ?: false
}

class Releases(private val app: Unify) {
    val status = MutableStateFlow("")
    val installed by lazy {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    }
    private var job: Job? = null

    fun check(manual: Boolean = false) {
        if (job?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!manual && (!app.flag("updates") || now - app.prefs.getLong("checked", 0) < 86400000))
            return
        job =
            app.scope.launch {
                status.value = "Checking GitHub Releases…"
                app.prefs.edit().putLong("checked", now).apply()
                try {
                    val tag =
                        withContext(Dispatchers.IO) {
                            val request =
                                Request.Builder()
                                    .url(
                                        "https://api.github.com/repos/samiulislam09/unify/releases/latest"
                                    )
                                    .build()
                            OkHttpClient.Builder()
                                .callTimeout(20, TimeUnit.SECONDS)
                                .followRedirects(false)
                                .build()
                                .newCall(request)
                                .execute()
                                .use {
                                    require(it.isSuccessful)
                                    val json = JSONObject(it.peekBody(524288).string())
                                    val tag = json.getString("tag_name")
                                    require(Regex("""v?\d{1,6}\.\d{1,6}\.\d{1,6}""").matches(tag))
                                    tag
                                }
                        }
                    val newer = newerVersion(tag, installed)
                    status.value =
                        if (newer) "New release available · $tag" else "You’re up to date."
                    if (newer) app.note("Unify $tag is available. See Settings.")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    status.value =
                        "No release information available. Check GitHub or try again later."
                }
            }
    }
}
