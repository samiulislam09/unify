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
    fun capabilities() {
        assertEquals(Access.ReceiveOnly, access(false, false))
        assertEquals(Access.Keyboard, access(false, true))
        assertEquals(Access.Focused, access(true, false))
        assertTrue(backoff(0) in 1000..1899)
        assertTrue(backoff(90) in 32000..32899)
    }
}
