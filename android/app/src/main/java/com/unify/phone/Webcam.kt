package com.unify.phone

import android.app.Activity
import android.graphics.*
import android.hardware.Camera
import android.os.*
import android.view.*
import android.widget.*
import com.unify.core.Unify
import com.unify.protocol.*
import com.unify.transport.Link
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import org.json.JSONObject

@Suppress("DEPRECATION")
class Webcam : Activity(), TextureView.SurfaceTextureListener {
    companion object {
        var current: Webcam? = null
            private set
    }

    private lateinit var preview: TextureView
    private var camera: Camera? = null
    private var front = true
    private var stream: Job? = null
    private var link: Link? = null
    private val session = uid()
    private var watch = 0L
    private var dimensions = 480 to 640
    private val app
        get() = application as Unify

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val l = app.links[intent.getStringExtra("peer")]
        if (l == null || !l.phone || !l.ready || app.projection != null || current != null) {
            finish()
            return
        }
        link = l
        current = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        preview = TextureView(this).apply { surfaceTextureListener = this@Webcam }
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(
                    TextView(context).apply {
                        text = "Camera shared with " + l.peer.name
                        textSize = 18f
                        setPadding(12, 48, 12, 12)
                    }
                )
                addView(
                    FrameLayout(context).apply { addView(preview) },
                    LinearLayout.LayoutParams(-1, 0, 1f),
                )
                addView(
                    LinearLayout(context).apply {
                        addView(
                            Button(context).apply {
                                text = "Switch camera"
                                setOnClickListener {
                                    front = !front
                                    open()
                                }
                            }
                        )
                        addView(
                            Button(context).apply {
                                text = "Stop sharing"
                                setOnClickListener { finish() }
                            }
                        )
                    }
                )
                setPadding(0, 24, 0, 80)
            }
        setContentView(root)
        stream =
            app.scope.launch {
                var last = 0L
                val deadline = SystemClock.elapsedRealtime() + 90000
                while (isActive && l.ready && app.links[l.id] === l) {
                    val t = SystemClock.elapsedRealtime()
                    if (t > (if (watch == 0L) deadline else watch)) break
                    if (t - last > 1400) {
                        l.send("screen.ready", obj("session" to session, "camera" to true))
                        last = t
                    }
                    if (camera != null && preview.isAvailable && watch > t && l.writable()) {
                        val b = preview.getBitmap(dimensions.first, dimensions.second)
                        if (b != null) {
                            val frame =
                                withContext(Dispatchers.Default) {
                                    try {
                                        val out = ByteArrayOutputStream()
                                        b.compress(Bitmap.CompressFormat.JPEG, 64, out)
                                        if (out.size() <= 245760) b64(out.toByteArray()) else null
                                    } finally {
                                        b.recycle()
                                    }
                                }
                            if (frame != null && isActive && l.ready)
                                l.send("screen.frame", obj("session" to session, "jpeg" to frame))
                        }
                    }
                    delay(125)
                }
                finish()
            }
    }

    fun command(l: Link, kind: String, data: JSONObject) {
        if (l !== link || session != data.optString("session")) return
        if (kind == "screen.watch") watch = SystemClock.elapsedRealtime() + 9000
        if (kind == "screen.stop") finish()
    }

    private fun release() {
        camera?.release()
        camera = null
    }

    private fun open() {
        release()
        try {
            val info = Camera.CameraInfo()
            val id =
                (0 until Camera.getNumberOfCameras()).firstOrNull {
                    Camera.getCameraInfo(it, info)
                    front == (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT)
                } ?: 0
            Camera.getCameraInfo(id, info)
            val dir = windowManager.defaultDisplay.rotation * 90
            val angle =
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT)
                    (360 - (info.orientation + dir) % 360) % 360
                else (info.orientation - dir + 360) % 360
            val c = Camera.open(id)
            camera = c
            val size = c.parameters.previewSize
            val ratio =
                if (angle % 180 == 0) size.width.toFloat() / size.height
                else size.height.toFloat() / size.width
            val parent = preview.parent as View
            val w = minOf(parent.width, (parent.height * ratio).toInt()).coerceAtLeast(1)
            preview.layoutParams = FrameLayout.LayoutParams(w, (w / ratio).toInt(), Gravity.CENTER)
            dimensions =
                if (ratio > 1) 800 to (800 / ratio).toInt() else (800 * ratio).toInt() to 800
            c.setDisplayOrientation(angle)
            c.setPreviewTexture(preview.surfaceTexture)
            c.startPreview()
        } catch (_: Exception) {
            app.note("Camera unavailable")
            finish()
        }
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
        open()
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}

    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}

    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onPause() {
        stream?.cancel()
        release()
        link?.send("screen.end", obj("session" to session))
        if (current === this) current = null
        super.onPause()
        finish()
    }
}
