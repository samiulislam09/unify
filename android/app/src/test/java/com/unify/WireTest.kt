package com.unify

import com.unify.clipboard.*
import com.unify.protocol.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    @Test
    fun envelope() {
        val e = event("phone", "mac", "clipboard.updated", obj("content" to "বাংলা\n🎵"))
        assertTrue(valid(JSONObject(e.toString()), "phone", "mac"))
        assertFalse(valid(e, "other", "mac"))
        assertFalse(valid(e, "phone", "mac", now() + 91000))
        assertFalse(valid(e.put("version", 2), "phone", "mac"))
        assertFalse(valid(JSONObject(), "a", "b"))
    }

    @Test
    fun privacy() {
        listOf("Your code 439320", "password", "a5B@81qz", " ".repeat(500), "a".repeat(65537))
            .forEach { assertFalse(allowed(it)) }
        assertTrue(allowed("বাংলা\nHello 🌏"))
        assertTrue(allowed("https://example.org"))
    }

    @Test
    fun duplicates() {
        val c = ClipClock()
        val t = now()
        assertTrue(c.accept(t, "a", "x"))
        assertFalse(c.accept(t, "a", "x"))
        assertFalse(c.accept(t + 5, "b", "x"))
        assertFalse(c.accept(t - 1, "d", "y"))
        assertTrue(c.accept(t + 10, "c", "z"))
    }

    @Test
    fun missedCopyOnlyWhileAllowed() {
        val window = CopyWindow()
        window.start(1000)
        window.permission("mac", true, 1100)
        assertFalse(window.fresh(0, 1200))
        assertFalse(window.fresh(900, 1200))
        assertFalse(window.eligible("mac", 1050))
        assertTrue(window.fresh(1200, 61199))
        assertFalse(window.fresh(1200, 61200))
        assertTrue(window.eligible("mac", 1200))
        window.observed(1200)
        assertFalse(window.fresh(1200, 5000))
        assertFalse(window.fresh(6000, 5000))
        window.permission("mac", false, 2100)
        assertFalse(window.eligible("mac", 2200))
        window.permission("mac", true, 2300)
        assertFalse(window.eligible("mac", 2200))
        window.start(3000)
        assertFalse(window.fresh(2900, 3100))
    }

    @Test
    fun capabilities() {
        assertEquals(Access.ReceiveOnly, access(false, false))
        assertEquals(Access.Keyboard, access(false, true))
        assertEquals(Access.Focused, access(true, false))
        assertTrue(backoff(0) in 1000..1899)
        assertTrue(backoff(90) in 32000..32899)
    }
}
