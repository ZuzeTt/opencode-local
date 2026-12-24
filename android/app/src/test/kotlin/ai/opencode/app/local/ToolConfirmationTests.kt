package ai.opencode.app.local

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolConfirmationTests {
    @After
    fun cleanUp() {
        ToolConfirmation.resetForTests()
    }

    @Test
    fun dangerousToolsAreOnlyTheFourDestructiveOnes() {
        assertEquals(setOf("sms_send", "ui_tap", "ui_swipe", "ui_type"), ToolConfirmation.DANGEROUS_TOOLS)
    }

    @Test
    fun requiresConfirmationMatchesTheNarrowedList() {
        for (name in listOf("sms_send", "ui_tap", "ui_swipe", "ui_type")) {
            assertTrue(name, ToolConfirmation.requiresConfirmation(name))
        }
        for (name in listOf(
            "clipboard_set", "notify", "open_url", "launch_app", "share_text", "open_settings",
            "media_control", "vibrate", "tts_speak", "tts_stop", "torch", "clipboard_get",
            "device_info", "sms_list", "ui_dump",
        )) {
            assertFalse(name, ToolConfirmation.requiresConfirmation(name))
        }
    }

    @Test
    fun sessionAllowanceIsPerToolAndResets() {
        ToolConfirmation.allowForSessionForTests("sms_send")
        assertTrue(ToolConfirmation.isAllowedForSession("sms_send"))
        assertFalse(ToolConfirmation.isAllowedForSession("ui_tap"))
        ToolConfirmation.resetForTests()
        assertFalse(ToolConfirmation.isAllowedForSession("sms_send"))
    }

    @Test
    fun summaryNamesToolAndIncludesRelevantArguments() {
        val args = JsonObject(
            mapOf(
                "address" to JsonPrimitive("10010"),
                "text" to JsonPrimitive("hello"),
            ),
        )
        val summary = ToolConfirmation.summarize("sms_send", args)
        assertTrue(summary.startsWith("android_sms_send\n"))
        assertTrue(summary.contains("address=10010"))
        assertTrue(summary.contains("text=hello"))
    }

    @Test
    fun summaryTruncatesLongValuesAndHandlesNoArguments() {
        val long = "x".repeat(300)
        val summary = ToolConfirmation.summarize("ui_type", JsonObject(mapOf("text" to JsonPrimitive(long))))
        assertTrue(summary.contains("text=${"x".repeat(160)}"))
        assertFalse(summary.contains("x".repeat(161)))
        assertEquals("android_ui_tap\n(no arguments)", ToolConfirmation.summarize("ui_tap", JsonObject(emptyMap())))
    }
}
