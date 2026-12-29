package dev.tyctyc.layouts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LayoutSchemaLoaderTest {

    @Test
    fun `all 3 built-in JSON layouts load cleanly via schema v1 without fallback`() {
        LayoutId.entries.forEach { id ->
            val result = LayoutsRegistry.loadResult(id)
            assertFalse(result.usedFallback, "Built-in layout ${id.code} unexpectedly used fallback: ${result.errors}")
            assertTrue(result.errors.isEmpty(), "Errors for ${id.code}: ${result.errors}")
            assertEquals(LayoutSchemaLoader.SCHEMA_VERSION_V1, result.layout.schemaVersion)
            assertEquals(LayoutDirection.LTR, result.layout.direction)
        }

        val us = LayoutsRegistry.get(LayoutId.US_QWERTY)
        val nordic = LayoutsRegistry.get(LayoutId.NORDIC)
        val ru = LayoutsRegistry.get(LayoutId.RU_JCUKEN)

        assertEquals("en-US", us.locale)
        assertEquals("Latn", us.script)
        assertNull(us.extendsId)

        assertEquals("sv-SE", nordic.locale)
        assertEquals("Latn", nordic.script)
        assertEquals(LayoutId.US_QWERTY, nordic.extendsId)
        assertEquals(us.symbolsRows, nordic.symbolsRows)
        assertEquals(us.splitBottomRow, nordic.splitBottomRow)

        assertEquals("ru-RU", ru.locale)
        assertEquals("Cyrl", ru.script)
        assertEquals(LayoutId.US_QWERTY, ru.extendsId)
        assertEquals(us.symbolsRows, ru.symbolsRows)
    }

    @Test
    fun `built-in hardwareOverride defines Nordic and RU scan codes without colliding with soft grid`() {
        val nordic = LayoutsRegistry.get(LayoutId.NORDIC)
        assertEquals("§", nordic.hardwareOverride["GRAVE"]?.normal)
        assertEquals("½", nordic.hardwareOverride["GRAVE"]?.shifted)
        assertEquals(41, nordic.hardwareOverride["GRAVE"]?.scanCode)
        assertEquals("å", nordic.hardwareOverride["LEFT_BRACKET"]?.normal)
        assertEquals(26, nordic.hardwareOverride["LEFT_BRACKET"]?.scanCode)
        assertEquals("ö", nordic.hardwareOverride["SEMICOLON"]?.normal)
        assertEquals(39, nordic.hardwareOverride["SEMICOLON"]?.scanCode)
        assertEquals("ä", nordic.hardwareOverride["APOSTROPHE"]?.normal)
        assertEquals(40, nordic.hardwareOverride["APOSTROPHE"]?.scanCode)

        // Soft grid keeps clean layout keys (no '§' leaking into letter rows)
        val softNordicNormals = nordic.rows.flatMap { it.keys }
            .mapNotNull { (it.action as? KeyAction.Character)?.normal }
            .toSet()
        assertFalse("§" in softNordicNormals)
        assertTrue(setOf("å", "ö", "ä").all { it in softNordicNormals })

        val ru = LayoutsRegistry.get(LayoutId.RU_JCUKEN)
        assertEquals("ё", ru.hardwareOverride["GRAVE"]?.normal)
        assertEquals("Ё", ru.hardwareOverride["GRAVE"]?.shifted)
        assertEquals(41, ru.hardwareOverride["GRAVE"]?.scanCode)
    }

    @Test
    fun `child layout using extends inherits layers and merges hardwareOverride`() {
        val childJson = """
            {
              "schemaVersion": 1,
              "id": "nordic",
              "locale": "nb-NO",
              "extends": "us_qwerty",
              "hardwareOverride": {
                "LEFT_BRACKET": { "scanCode": 26, "normal": "å", "shifted": "Å", "capsLockAffected": true }
              }
            }
        """.trimIndent()

        val parent = LayoutsRegistry.get(LayoutId.US_QWERTY)
        val fallback = LayoutsRegistry.defaultFallback(LayoutId.NORDIC)

        val result = LayoutSchemaLoader.parseAndValidate(
            rawJson = childJson,
            fallback = fallback,
            parentResolver = { if (it == LayoutId.US_QWERTY) parent else null },
        )

        assertFalse(result.usedFallback, "Expected valid inherited layout, errors: ${result.errors}")
        assertEquals("nb-NO", result.layout.locale)
        assertEquals("Latn", result.layout.script)
        assertEquals(parent.rows, result.layout.rows)
        assertEquals(parent.symbolsRows, result.layout.symbolsRows)
        // Inherited GRAVE from parent + overridden LEFT_BRACKET from child
        assertNotNull(result.layout.hardwareOverride["GRAVE"])
        assertEquals("å", result.layout.hardwareOverride["LEFT_BRACKET"]?.normal)
    }

    @Test
    fun `broken JSON or wrong schemaVersion falls back safely without throwing`() {
        val fallback = LayoutsRegistry.defaultFallback(LayoutId.US_QWERTY)
        val brokenInputs = listOf(
            null,
            "",
            "{ truncated json",
            "[]",
            """{ "schemaVersion": 2, "id": "us_qwerty", "locale": "en-US", "script": "Latn", "direction": "LTR" }""",
            """{ "schemaVersion": 1, "id": "unknown_layout", "locale": "de-DE", "script": "Latn", "direction": "LTR" }""",
        )

        brokenInputs.forEach { raw ->
            val result = LayoutSchemaLoader.parseAndValidate(raw, fallback)
            assertTrue(result.usedFallback, "Expected fallback for: $raw")
            assertEquals(fallback, result.layout)
            assertTrue(result.errors.isNotEmpty())
        }
    }

    @Test
    fun `rejects duplicate key ids, empty rows, and emoji outputs`() {
        val fallback = LayoutsRegistry.defaultFallback(LayoutId.US_QWERTY)
        val parent = LayoutsRegistry.get(LayoutId.US_QWERTY)

        val duplicateIdJson = """
            {
              "schemaVersion": 1,
              "id": "us_qwerty",
              "locale": "en-US",
              "script": "Latn",
              "direction": "LTR",
              "layers": {
                "base": {
                  "rows": [
                    [
                      { "id": "dup_key", "kind": "char", "output": "a", "splitSide": "LEFT" },
                      { "id": "dup_key", "kind": "char", "output": "b", "splitSide": "RIGHT" }
                    ]
                  ]
                },
                "shift": {
                  "rows": [
                    [
                      { "id": "s1", "kind": "char", "output": "A", "splitSide": "LEFT" },
                      { "id": "s2", "kind": "char", "output": "B", "splitSide": "RIGHT" }
                    ]
                  ]
                }
              }
            }
        """.trimIndent()
        val dupResult = LayoutSchemaLoader.parseAndValidate(duplicateIdJson, fallback)
        assertTrue(dupResult.usedFallback)
        assertTrue(dupResult.errors.any { it.contains("Duplicate key id", ignoreCase = true) })

        val emptyRowJson = """
            {
              "schemaVersion": 1,
              "id": "nordic",
              "extends": "us_qwerty",
              "layers": {
                "base": { "rows": [ [] ] },
                "shift": { "rows": [ [] ] }
              }
            }
        """.trimIndent()
        val emptyRowResult = LayoutSchemaLoader.parseAndValidate(emptyRowJson, fallback) { parent }
        assertTrue(emptyRowResult.usedFallback)
        assertTrue(emptyRowResult.errors.any { it.contains("non-empty", ignoreCase = true) })

        val emojiJson = """
            {
              "schemaVersion": 1,
              "id": "nordic",
              "extends": "us_qwerty",
              "hardwareOverride": {
                "GRAVE": { "scanCode": 41, "normal": "😀", "shifted": "😎" }
              }
            }
        """.trimIndent()
        val emojiResult = LayoutSchemaLoader.parseAndValidate(emojiJson, fallback) { parent }
        assertTrue(emojiResult.usedFallback)
        assertTrue(emojiResult.errors.any { it.contains("emoji", ignoreCase = true) })
    }

    @Test
    fun `rejects self-inheritance, inheritance cycles, and reserved modifier overrides like AltGr`() {
        val fallbackNordic = LayoutsRegistry.defaultFallback(LayoutId.NORDIC)
        val fallbackUs = LayoutsRegistry.defaultFallback(LayoutId.US_QWERTY)

        val selfExtendJson = """
            {
              "schemaVersion": 1,
              "id": "nordic",
              "extends": "nordic"
            }
        """.trimIndent()
        val selfResult = LayoutSchemaLoader.parseAndValidate(selfExtendJson, fallbackNordic) { fallbackNordic }
        assertTrue(selfResult.usedFallback)
        assertTrue(selfResult.errors.any { it.contains("extend itself", ignoreCase = true) })

        // Mutual inheritance cycle in bundle: us_qwerty -> nordic -> us_qwerty
        val bundleResults = LayoutSchemaLoader.parseBundle(
            rawById = mapOf(
                LayoutId.US_QWERTY to """{ "schemaVersion": 1, "id": "us_qwerty", "extends": "nordic" }""",
                LayoutId.NORDIC to """{ "schemaVersion": 1, "id": "nordic", "extends": "us_qwerty" }""",
            ),
            fallbacks = mapOf(
                LayoutId.US_QWERTY to fallbackUs,
                LayoutId.NORDIC to fallbackNordic,
            ),
        )
        assertTrue(bundleResults[LayoutId.US_QWERTY]!!.usedFallback)
        assertTrue(bundleResults[LayoutId.NORDIC]!!.usedFallback)

        // Attempt to hijack AltGr (ALT_RIGHT / scanCode 100) via hardwareOverride
        val altGrHijackJson = """
            {
              "schemaVersion": 1,
              "id": "nordic",
              "extends": "us_qwerty",
              "hardwareOverride": {
                "ALT_RIGHT": { "scanCode": 100, "normal": "@", "shifted": "@" }
              }
            }
        """.trimIndent()
        val altGrResult = LayoutSchemaLoader.parseAndValidate(altGrHijackJson, fallbackNordic) { fallbackUs }
        assertTrue(altGrResult.usedFallback)
        assertTrue(altGrResult.errors.any { it.contains("modifier", ignoreCase = true) })
    }
}
