package com.unify

import com.unify.clipboard.*
import com.unify.protocol.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    @Test
    fun smartActions() {
        assertEquals(Smart.DIAL, smartAction("+8801712345678"))
        assertEquals(Smart.ADDRESS, smartAction("12 Main Street, Leeds"))
        assertEquals(Smart.WEB, smartAction("https://example.org"))
        assertEquals(Smart.CODE, smartAction("const x = 3"))
        assertNull(smartAction("123456"))
        assertNull(smartAction("file:///private"))
        assertNull(smartAction("https://user@example.org"))
        assertEquals("let x = 1", cleanCode("\u0060\u0060\u0060js\nlet x = 1\n\u0060\u0060\u0060"))
    }

    @Test
    fun releaseVersions() {
        assertTrue(com.unify.core.newerVersion("v0.10.0", "0.4.0"))
        for (tag in listOf("v0.4.0", "v0.3.9", "beta", "v1.2.3-rc", "2.2.2/other")) assertFalse(
            com.unify.core.newerVersion(tag, "0.4.0")
        )
    }

    @Test
    fun screenshotsAndHandoff() {
        assertTrue(com.unify.phone.screenshot("Screenshot_2026-02-26.png", "image/png"))
        assertTrue(com.unify.phone.screenshot("Screen Capture 9.jpeg", "image/jpeg"))
        assertFalse(com.unify.phone.screenshot("Other.png", "image/png"))
        assertFalse(com.unify.phone.screenshot("Screenshot.pdf", "application/pdf"))
        assertTrue(com.unify.phone.webLink("https://example.org/demo"))
        for (url in
            listOf(
                "file:///local",
                "https://someone@example.org/",
                "javascript:alert(1)",
                "http://",
            )) assertFalse(com.unify.phone.webLink(url))
    }

    @Test
    fun orderedImagePartsAreBoundedAndKeepTheOriginalCopyId() {
        val clip = ClipValue(PNG, b64(ByteArray(400000) { it.toByte() }))
        val original = clip.eventFor("phone", "mac", uid(), now())
        val parts = imageParts(original).toList()
        assertEquals(3, parts.size)
        val reader = PictureAssembly()
        assertTrue(runCatching { reader.part(parts[1]) }.isFailure)
        assertNull(reader.part(parts[0]))
        assertTrue(runCatching { reader.part(parts[2]) }.isFailure)
        assertNull(reader.part(parts[1]))
        val restored = reader.part(parts[2])!!
        assertEquals(original.getString("id"), restored.getString("id"))
        assertEquals(clip.content, restored.getJSONObject("payload").getString("content"))
        parts[0].getJSONObject("payload").put("total", 17)
        assertTrue(runCatching { reader.part(parts[0]) }.isFailure)
        parts[0].getJSONObject("payload").put("total", 3)
        parts[0].put("timestamp", now() - 61000)
        assertTrue(runCatching { reader.part(parts[0]) }.isFailure)
    }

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
