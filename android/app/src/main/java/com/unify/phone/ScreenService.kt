package com.unify.phone

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.*
import android.media.*
import android.media.projection.*
import android.os.*
import android.util.DisplayMetrics
import android.view.Display
import com.unify.core.Unify
import com.unify.protocol.*
import com.unify.transport.Link
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import org.json.JSONObject

@Suppress("DEPRECATION")
fun Context.screenSize(): Pair<Int, Int> {
    val metrics = DisplayMetrics()
    getSystemService(DisplayManager::class.java)
        .getDisplay(Display.DEFAULT_DISPLAY)
        .getRealMetrics(metrics)
    return metrics.widthPixels to metrics.heightPixels
}

fun captureIntent(context: Context, control: Boolean): Intent {
    val mgr = context.getSystemService(MediaProjectionManager::class.java)
    return if (control && Build.VERSION.SDK_INT >= 34)
        mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    else mgr.createScreenCaptureIntent()
}

class ScreenService : Service() {
    private val app
        get() = application as Unify

    private var link: Link? = null
    val peer
        get() = link?.id

    private var control = false
    private var typing = false
    private val session = uid()
    private val main = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var watching = 0L
    @Volatile private var busy = false
    private var size = 0 to 0
    private var lastGesture = 0L
    private var lastFrame = 0L
    private var still: String? = null
    private var ended = false
    private val deadline = SystemClock.elapsedRealtime() + 90000

    private fun unlocked() =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isDeviceLocked

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i == null || i.action == "stop") {
            end()
            return START_NOT_STICKY
        }
        if (projection != null || ended) return START_NOT_STICKY
        try {
            val l = app.links[i.getStringExtra("peer")] ?: error("Disconnected")
            check(l.ready && l.phone && app.ui.value.active && unlocked())
            val result = i.getParcelableExtra<Intent>("result") ?: error("No consent")
            control = i.getBooleanExtra("control", false) && TouchService.current != null
            typing = i.getBooleanExtra("typing", false) && app.flag("typing." + l.id)
            link = l
            val channel = "share-screen"
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(
                        channel,
                        "Screen sharing",
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
            val stop =
                PendingIntent.getService(
                    this,
                    5,
                    Intent(this, ScreenService::class.java).setAction("stop"),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            val n =
                Notification.Builder(this, channel)
                    .setSmallIcon(android.R.drawable.ic_menu_view)
                    .setContentTitle("Sharing screen with " + l.peer.name)
                    .setContentText(if (control || typing) "Remote input allowed" else "View only")
                    .setOngoing(true)
                    .addAction(
                        Notification.Action.Builder(
                                null as android.graphics.drawable.Icon?,
                                "Stop sharing",
                                stop,
                            )
                            .build()
                    )
                    .build()
            startForeground(8, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val p =
                getSystemService(MediaProjectionManager::class.java)
                    .getMediaProjection(Activity.RESULT_OK, result) ?: error("No projection")
            projection = p
            worker = HandlerThread("Unify frames").apply { start() }
            p.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        end()
                    }

                    override fun onCapturedContentResize(w: Int, h: Int) {
                        if (!ended) runCatching { resize(w to h) }.onFailure { end() }
                    }
                },
                main,
            )
            resize(screenSize())
            app.projection = this
            app.refresh()
            main.post(checkSession)
        } catch (_: Exception) {
            app.note("Screen sharing unavailable. Reconnect and try again.")
            end()
        }
        return START_NOT_STICKY
    }

    private val checkSession =
        object : Runnable {
            override fun run() {
                if (ended) return
                val l = link ?: return end()
                val time = SystemClock.elapsedRealtime()
                if (
                    !unlocked() ||
                        !l.ready ||
                        app.links[l.id] !== l ||
                        time > (if (watching == 0L) deadline else watching)
                )
                    return end()
                if (Build.VERSION.SDK_INT < 34)
                    runCatching { resize(screenSize()) }
                        .onFailure {
                            end()
                            return
                        }
                if (!ended)
                    l.send(
                        "screen.ready",
                        obj(
                            "session" to session,
                            "typing" to
                                (typing && app.flag("typing." + l.id) && size == screenSize()),
                            "control" to
                                (control && TouchService.current != null && size == screenSize()),
                        ),
                    )
                main.postDelayed(this, 1600)
            }
        }

    private fun resize(dimensions: Pair<Int, Int>) {
        if (size == dimensions) return
        size = dimensions
        val (x, y) = dimensions
        require(x > 0 && y > 0)
        val scale = minOf(1.0, 960.0 / maxOf(x, y))
        val w = maxOf(1, (x * scale).roundToInt())
        val h = maxOf(1, (y * scale).roundToInt())
        val next = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val old = reader
        reader = next
        val handler = Handler(worker!!.looper)
        next.setOnImageAvailableListener(
            { source ->
                runCatching {
                        source.acquireLatestImage()?.use { img ->
                            val t = SystemClock.elapsedRealtime()
                            if (reader !== source || (watching != 0L && t > watching) || busy)
                                return@use
                            if (t - lastFrame < 130) SystemClock.sleep(130 - (t - lastFrame))
                            lastFrame = SystemClock.elapsedRealtime()
                            val bytes = jpeg(img) ?: return@use
                            val encoded = b64(bytes)
                            busy = true
                            main.post {
                                try {
                                    if (source === reader) still = encoded
                                    val l = link
                                    if (
                                        !ended &&
                                            source === reader &&
                                            unlocked() &&
                                            l != null &&
                                            l.writable() &&
                                            SystemClock.elapsedRealtime() < watching
                                    ) {
                                        l.send(
                                            "screen.frame",
                                            obj("session" to session, "jpeg" to encoded),
                                        )
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                    .onFailure { if (source === reader) main.post { end() } }
            },
            handler,
        )
        old?.let { handler.post { it.close() } }
        val dpi = resources.displayMetrics.densityDpi
        val current = display
        if (current == null) {
            display =
                projection!!.createVirtualDisplay(
                    "Unify",
                    w,
                    h,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    next.surface,
                    null,
                    main,
                ) ?: error("Cannot capture")
        } else {
            current.resize(w, h, dpi)
            current.surface = next.surface
        }
    }

    private fun jpeg(image: Image): ByteArray? {
        val plane = image.planes.first()
        require(plane.pixelStride == 4)
        val w = image.width
        val h = image.height
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val buf = plane.buffer
            if (plane.rowStride == w * 4) bitmap.copyPixelsFromBuffer(buf)
            else {
                val stride = plane.rowStride
                val packed = java.nio.ByteBuffer.allocate(w * h * 4)
                for (y in 0 until h) {
                    buf.limit(y * stride + w * 4).position(y * stride)
                    packed.put(buf)
                }
                packed.flip()
                bitmap.copyPixelsFromBuffer(packed)
            }
            for (quality in listOf(65, 39, 20)) {
                val bytes = ByteArrayOutputStream()
                if (
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes) &&
                        bytes.size() <= 245760
                )
                    return bytes.toByteArray()
            }
            return null
        } finally {
            bitmap.recycle()
        }
    }

    fun command(l: Link, kind: String, data: JSONObject) {
        if (ended || link !== l || data.optString("session") != session) return
        val time = SystemClock.elapsedRealtime()
        when (kind) {
            "screen.watch" -> {
                watching = time + 9000
                still?.let {
                    if (unlocked() && l.writable())
                        l.send("screen.frame", obj("session" to session, "jpeg" to it))
                }
            }
            "screen.stop" -> end()
            "screen.type" ->
                if (
                    typing &&
                        size == screenSize() &&
                        time < watching &&
                        unlocked() &&
                        app.flag("typing." + l.id)
                ) {
                    val ok =
                        com.unify.clipboard.UnifyKeyboard.current?.type(data.optString("text")) ==
                            true
                    l.send(
                        "phone.message",
                        obj(
                            "message" to
                                if (ok) "Text entered"
                                else "Select Unify Keyboard and focus a regular text field"
                        ),
                    )
                }
            "screen.gesture" ->
                if (
                    control &&
                        time < watching &&
                        time - lastGesture > 150 &&
                        unlocked() &&
                        size == screenSize()
                ) {
                    lastGesture = time
                    TouchService.current?.perform(data, size)
                }
        }
    }

    fun disconnect(id: String) {
        if (id == peer) end()
    }

    fun end() {
        if (ended) return
        ended = true
        still = null
        main.removeCallbacks(checkSession)
        link?.send("screen.end", obj("session" to session))
        link = null
        if (app.projection === this) {
            app.projection = null
            app.refresh()
        }
        display?.release()
        val last = reader
        reader = null
        worker?.let {
            Handler(it.looper).post { last?.close() }
            it.quitSafely()
        }
        projection?.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }
}
