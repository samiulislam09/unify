package com.unify

import android.content.*
import androidx.test.platform.app.InstrumentationRegistry
import com.unify.clipboard.*
import org.junit.Assert.*
import org.junit.Test

class ProbeTest {
    @Test
    fun quickShareChecksSelections() {
        val a = android.net.Uri.parse("content://photos/a")
        val b = android.net.Uri.parse("content://photos/b")
        val request =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a, b))
                clipData = ClipData.newRawUri("duplicate", a)
            }
        assertEquals(listOf(a, b), sharedUris(request))
        for (uri in listOf("file:///local", "content://com.unify.clipboard/image")) {
            val bad =
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(uri))
            assertTrue(runCatching { sharedUris(bad) }.isFailure)
        }
        request.putParcelableArrayListExtra(
            Intent.EXTRA_STREAM,
            ArrayList((1..25).map { android.net.Uri.parse("content://photos/" + it) }),
        )
        assertTrue(runCatching { sharedUris(request) }.isFailure)
    }

    @Test
    fun remoteAndConfidentialClipsAreNeverForwarded() {
        assertFalse(receivedClip("remote").description.canForward())
        val clip = ClipData.newPlainText("test", "local")
        assertTrue(clip.description.canForward())
        clip.description.extras =
            android.os.PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        assertFalse(clip.description.canForward())
    }

    @Test
    fun backgroundRead() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val activity =
            inst.startActivitySync(
                Intent(ctx, Probe::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        for (i in 0..100) {
            if (activity.hasWindowFocus()) break else Thread.sleep(150)
        }
        assertTrue(activity.hasWindowFocus())
        cm.setPrimaryClip(ClipData.newPlainText("test", "Unify বাংলা"))
        assertEquals("Unify বাংলা", cm.primaryClip?.plainText())
        inst.uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
        )
        for (i in 0..100) {
            if (!activity.hasWindowFocus()) break else Thread.sleep(150)
        }
        Thread.sleep(500)
        assertFalse(activity.hasWindowFocus())
        assertEquals(isKeyboard(ctx), cm.primaryClip?.plainText() == "Unify বাংলা")
        inst.runOnMainSync { activity.finish() }
    }
}
