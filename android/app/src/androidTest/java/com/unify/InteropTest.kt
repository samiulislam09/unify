package com.unify

import android.content.*
import androidx.test.platform.app.InstrumentationRegistry
import com.unify.clipboard.isKeyboard
import com.unify.clipboard.plainText
import com.unify.core.Unify
import org.junit.*
import org.junit.Assert.*

class InteropTest {
    @Test
    fun pairedClipboard() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as Unify
        val file = java.io.File(app.filesDir, "android-test.unify")
        Assume.assumeTrue(file.exists())
        val invite = file.readText()
        file.delete()
        val activity =
            inst.startActivitySync(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        fun waitUntil(label: String, condition: () -> Boolean) {
            repeat(160) {
                if (condition()) return
                Thread.sleep(150)
            }
            fail(label + " / " + app.ui.value.message)
        }
        waitUntil("focus") { activity.hasWindowFocus() && app.initialized }
        assumeIsolated(app)
        try {
            inst.runOnMainSync {
                app.start()
                app.pair(invite, "")
            }
            waitUntil("pairing") { app.ui.value.online.isNotEmpty() }
            val keyboard = isKeyboard(app)
            // The test APK has a different UID. Only the selected default IME should
            // be able to send the copy before the fixture yields focus.
            inst.runOnMainSync {
                activity.startActivity(Intent(inst.context, CopyFixture::class.java))
            }
            waitUntil("external app focus") { !activity.hasWindowFocus() }
            if (keyboard) {
                waitUntil("background delivery") {
                    !activity.hasWindowFocus() &&
                        app.cm.primaryClip?.plainText() == "Desktop বাংলা 🟢"
                }
            }
            waitUntil("return to Unify") { activity.hasWindowFocus() }
            waitUntil("desktop reply") { app.cm.primaryClip?.plainText() == "Desktop বাংলা 🟢" }
            waitUntil("incoming file") { app.files.items.value.isNotEmpty() }
            val job = app.files.items.value.values.first()
            inst.runOnMainSync { app.files.accept(job.id) }
            waitUntil("download") { app.files.items.value.isEmpty() }
            val resolver = app.contentResolver
            val collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri =
                resolver
                    .query(collection, arrayOf("_id"), "_display_name=?", arrayOf(job.name), null)!!
                    .use {
                        assertTrue("verified download", it.moveToFirst())
                        android.content.ContentUris.withAppendedId(collection, it.getLong(0))
                    }
            try {
                val bytes = resolver.openInputStream(uri)!!.use { it.readBytes() }
                assertEquals(1300033, bytes.size)
                assertTrue(bytes.all { it.toInt() == 73 })
                inst.runOnMainSync { app.files.offer(job.peer, listOf(uri)) }
                waitUntil("file return") {
                    app.ui.value.message == "File offered" && app.files.items.value.isEmpty()
                }
            } finally {
                resolver.delete(uri, null, null)
            }
        } finally {
            inst.runOnMainSync {
                app.ui.value.peers.forEach { app.remove(it.id) }
                app.stop()
                activity.finish()
            }
        }
    }

    private fun assumeIsolated(app: Unify) {
        Assume.assumeTrue(app.ui.value.peers.isEmpty())
    }
}
