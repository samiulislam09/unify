package com.unify

import android.content.*
import androidx.test.platform.app.InstrumentationRegistry
import com.unify.clipboard.*
import org.junit.Assert.*
import org.junit.Test

class ProbeTest {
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
        assertEquals("Unify বাংলা", read(cm))
        inst.uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
        )
        for (i in 0..100) {
            if (!activity.hasWindowFocus()) break else Thread.sleep(150)
        }
        Thread.sleep(500)
        assertFalse(activity.hasWindowFocus())
        assertEquals(isKeyboard(ctx), read(cm) == "Unify বাংলা")
        inst.runOnMainSync { activity.finish() }
    }
}
