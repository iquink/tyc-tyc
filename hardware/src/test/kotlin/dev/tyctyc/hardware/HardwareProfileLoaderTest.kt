package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HardwareProfileLoaderTest {

    @Test
    fun `valid JSON profile loads cleanly without fallback`() {
        val json = """
            {
              "name": "my-travel-kb",
              "enabledLayouts": ["us_qwerty", "ru_jcuken", "nordic"],
              "switchBindings": [
                { "keyCode": "CAPS_LOCK" },
                { "keyCode": "SPACE", "ctrl": true },
                { "keyCode": "DIGIT_2", "alt": true, "targetLayout": "ru_jcuken" }
              ],
              "keyOverrides": {
                "nordic": {
                  "GRAVE": { "normal": "~", "shifted": "`", "capsLockAffected": false }
                }
              }
            }
        """.trimIndent()

        val result = HardwareProfileLoader.parseAndValidate(json)
        assertFalse(result.usedFallback)
        assertTrue(result.errors.isEmpty())
        assertEquals("my-travel-kb", result.profile.name)
        assertEquals(3, result.profile.switchBindings.size)
        assertEquals(LayoutId.RU_JCUKEN, result.profile.switchBindings[2].targetLayout)
        assertEquals(
            HardwareKeyOutput("~", "`", capsLockAffected = false),
            result.profile.keyOverrides[LayoutId.NORDIC]?.get(HardwareKeyCode.GRAVE),
        )
    }

    @Test
    fun `toJson round-trips back to an identical HardwareProfile`() {
        val serialized = HardwareProfileLoader.toJson(HardwareProfile.DEFAULT)
        val reloaded = HardwareProfileLoader.parseAndValidate(serialized)

        assertFalse(reloaded.usedFallback)
        assertTrue(reloaded.errors.isEmpty())
        assertEquals(HardwareProfile.DEFAULT, reloaded.profile)
    }

    @Test
    fun `malformed JSON never throws and falls back to DEFAULT`() {
        val brokenInputs = listOf(
            null,
            "",
            "   ",
            "{ invalid json",
            "[]",
            "\"just a string\"",
        )

        brokenInputs.forEach { raw ->
            val result = HardwareProfileLoader.parseAndValidate(raw)
            assertTrue(result.usedFallback, "Expected fallback for input: $raw")
            assertEquals(HardwareProfile.DEFAULT, result.profile)
            assertTrue(result.errors.isNotEmpty())
        }
    }

    @Test
    fun `invalid schema, unknown layouts, or bad bindings safely fall back to DEFAULT`() {
        val invalidProfiles = listOf(
            // Unknown layout outside MVP-0
            """{ "enabledLayouts": ["us_qwerty", "de_qwertz"] }""",
            // Duplicate layouts
            """{ "enabledLayouts": ["nordic", "nordic"] }""",
            // Unknown top-level field
            """{ "name": "x", "unknownField": 123 }""",
            // Unknown keyCode in binding
            """{ "switchBindings": [ { "keyCode": "NOT_A_KEY", "ctrl": true } ] }""",
            // Wrong modifier type (string instead of boolean)
            """{ "switchBindings": [ { "keyCode": "SPACE", "ctrl": "true" } ] }""",
            // targetLayout not present in enabledLayouts
            """{ "enabledLayouts": ["us_qwerty"], "switchBindings": [ { "keyCode": "SPACE", "ctrl": true, "targetLayout": "nordic" } ] }""",
            // Empty override string
            """{ "keyOverrides": { "us_qwerty": { "Q": { "normal": "", "shifted": "Q" } } } }""",
        )

        invalidProfiles.forEach { json ->
            val result = HardwareProfileLoader.parseAndValidate(json)
            assertTrue(result.usedFallback, "Expected fallback for invalid profile: $json")
            assertEquals(HardwareProfile.DEFAULT, result.profile)
            assertTrue(result.errors.isNotEmpty(), "Expected validation errors for: $json")
        }
    }
}
