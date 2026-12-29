package com.unify

import android.content.*
import androidx.test.platform.app.InstrumentationRegistry
import com.unify.clipboard.*
import org.junit.Assert.*
import org.junit.Test

class ProbeTest {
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
