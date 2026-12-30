package com.unify

import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.unify.clipboard.ImageProvider
import com.unify.clipboard.Vault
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
            repeat(320) {
                if (condition()) return
                Thread.sleep(150)
            }
            fail(label + " / " + app.ui.value.message)
        }
        waitUntil("focus") { activity.hasWindowFocus() && app.initialized }
        assumeIsolated(app)
        try {
            inst.runOnMainSync {
                if (!app.flag("images")) app.toggle("images")
                if (!app.flag("history")) app.toggle("history")
                app.start()
                app.pair(invite, "")
            }
            waitUntil("pairing") { app.ui.value.online.isNotEmpty() }
            val peer = app.ui.value.online.first()
            inst.runOnMainSync {
                app.links[peer]!!.send(
                    "phone.link",
                    com.unify.protocol.obj("value" to "https://example.org/unify"),
                )
            }
            waitUntil("browser handoff") {
                app.actions.prompt.value?.value == "https://example.org/phone"
            }
            app.actions.prompt.value = null
            // The test server closes the first socket after our acknowledgement.
            val original = app.links.getValue(peer)
            inst.runOnMainSync {
                assertTrue(
                    original.send(
                        "phone.link",
                        com.unify.protocol.obj("value" to "https://example.org/reconnect"),
                    )
                )
            }
            waitUntil("automatic reconnect without a new code") {
                peer in app.ui.value.online && app.links[peer] !== original
            }
            assertEquals(1, app.ui.value.peers.size)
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
            assertTrue(app.links[job.peer]!!.phone)
            app.files.partial(job).writeBytes(ByteArray(199999) { 73 })
            inst.runOnMainSync {
                app.files.accept(job.id)
                assertEquals(199999L, app.files.items.value[job.id]?.done)
            }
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
                val share =
                    Intent(Intent.ACTION_SEND).apply {
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("file", uri)
                    }
                assertEquals(listOf(uri), sharedUris(share))
                inst.runOnMainSync { app.files.offer(job.peer, sharedUris(share)) }
                waitUntil("file return") {
                    app.ui.value.message == "File offered" && app.files.items.value.isEmpty()
                }
            } finally {
                resolver.delete(uri, null, null)
            }
            val photos = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val pic =
                resolver.insert(
                    photos,
                    ContentValues().apply {
                        put("_display_name", "unify-picture-test.png")
                        put("mime_type", "image/png")
                    },
                )!!
            try {
                val rng = java.util.Random(5)
                val pixels = IntArray(512 * 512) { rng.nextInt() or 0xff000000.toInt() }
                val bmp = Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888)
                resolver.openOutputStream(pic)!!.use {
                    assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                bmp.recycle()
                inst.runOnMainSync {
                    app.cm.setPrimaryClip(ClipData.newUri(resolver, "photo", pic))
                }
                fun pasted() = app.cm.primaryClip?.getItemAt(0)?.uri
                waitUntil("image reply") { pasted()?.authority == ImageProvider.AUTHORITY }
                val returned = pasted()!!
                val reply =
                    resolver.openInputStream(returned)!!.use { BitmapFactory.decodeStream(it) }!!
                assertEquals(600, reply.width)
                assertEquals(420, reply.height)
                assertEquals(0xff153a7b.toInt(), reply.getPixel(0, 0))
                reply.recycle()
                waitUntil("encrypted history") { app.vault.revision.value >= 4 }
                val disk = Vault(app)
                val entries = disk.list()
                assertEquals(2, entries.count { it.thumbnail != null })
                disk.pin(entries.first().id)
                assertTrue(disk.list().first().pinned)
                val first = entries.filter { it.thumbnail != null }.last()
                inst.runOnMainSync { app.restoreClip(first.id) }
                waitUntil("image recall") {
                    pasted() != returned && pasted()?.authority == ImageProvider.AUTHORITY
                }
                val restored =
                    resolver.openInputStream(pasted()!!)!!.use { BitmapFactory.decodeStream(it) }!!
                assertEquals(512, restored.width)
                assertEquals(pixels[0], restored.getPixel(0, 0))
                restored.recycle()
                disk.remove(first.id)
                assertTrue(disk.list().none { it.id == first.id })
                disk.remove()
                assertTrue(disk.list().isEmpty())
                if (InstrumentationRegistry.getArguments().getString("phone") in listOf("1", "2")) {
                    inst.runOnMainSync { app.note("Ready for phone tools tests") }
                    repeat(490) {
                        if (app.actions.prompt.value?.value == "https://example.org/finished")
                            return
                        Thread.sleep(1000)
                    }
                    fail("Phone tools timed out")
                }
            } finally {
                resolver.delete(pic, null, null)
            }
        } finally {
            inst.runOnMainSync {
                app.ui.value.peers.forEach { app.remove(it.id) }
                app.stop()
                if (app.flag("history")) app.toggle("history")
                if (app.flag("images")) app.toggle("images")
                activity.finish()
            }
        }
    }

    private fun assumeIsolated(app: Unify) {
        Assume.assumeTrue(app.ui.value.peers.isEmpty())
    }
}
