package dev.tyctyc.layouts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LayoutsRegistryTest {

    @Test
    fun `registry exposes strictly the 3 MVP-0 layouts`() {
        val layouts = LayoutsRegistry.all()
        assertEquals(3, layouts.size)
        assertEquals(
            listOf(LayoutId.RU_JCUKEN, LayoutId.NORDIC, LayoutId.US_QWERTY),
            layouts.map { it.id },
        )
    }

    @Test
    fun `ru jcuken contains Russian letter rows and uppercase shifted values`() {
        val ru = LayoutsRegistry.get(LayoutId.RU_JCUKEN)
        val chars = ru.rows
            .flatMap { it.keys }
            .mapNotNull { it.action as? KeyAction.Character }
            .associate { it.normal to it.shifted }

        assertEquals("Й", chars["й"])
        assertEquals("Ц", chars["ц"])
        assertEquals("У", chars["у"])
        assertEquals("Ж", chars["ж"])
        assertEquals("Э", chars["э"])
        assertEquals("Ю", chars["ю"])
    }

    @Test
    fun `nordic layout includes å, ä, ö with uppercase shifted variants`() {
        val nordic = LayoutsRegistry.get(LayoutId.NORDIC)
        val chars = nordic.rows
            .flatMap { it.keys }
            .mapNotNull { it.action as? KeyAction.Character }
            .associate { it.normal to it.shifted }

        assertEquals("Å", chars["å"])
        assertEquals("Ä", chars["ä"])
        assertEquals("Ö", chars["ö"])
        assertEquals("Q", chars["q"])
    }

    @Test
    fun `us qwerty contains standard ASCII letters without Nordic extras`() {
        val us = LayoutsRegistry.get(LayoutId.US_QWERTY)
        val normals = us.rows
            .flatMap { it.keys }
            .mapNotNull { (it.action as? KeyAction.Character)?.normal }
            .toSet()

        assertTrue(setOf("q", "w", "e", "r", "t", "y", "a", "z", "m").all { it in normals })
        assertFalse("å" in normals)
        assertFalse("ä" in normals)
        assertFalse("ö" in normals)
    }

    @Test
    fun `no layout or symbols layer contains emoji or surrogate characters`() {
        LayoutsRegistry.all().forEach { layout ->
            val allActions = (layout.rows + layout.symbolsRows).flatMap { it.keys }.map { it.action }
            allActions.filterIsInstance<KeyAction.Character>().forEach { ch ->
                assertFalse(
                    ch.normal.any { Character.isSurrogate(it) } || ch.shifted.any { Character.isSurrogate(it) },
                    "Surrogate/emoji character found in ${layout.id}: $ch",
                )
            }
        }
    }

    @Test
    fun `splitRows divides every row into left and right halves with dual Space on bottom row`() {
        LayoutsRegistry.all().forEach { layout ->
            val split = layout.splitRows(symbols = false)
            assertEquals(4, split.size)
            split.forEachIndexed { idx, row ->
                assertTrue(row.left.isNotEmpty(), "Row $idx left half empty in ${layout.id}")
                assertTrue(row.right.isNotEmpty(), "Row $idx right half empty in ${layout.id}")
            }
            val bottom = split.last()
            assertTrue(bottom.left.any { it.action == KeyAction.Space })
            assertTrue(bottom.right.any { it.action == KeyAction.Space })
        }
    }

    @Test
    fun `LayoutId cycles predictably and resolves codes case-insensitively`() {
        assertEquals(LayoutId.NORDIC, LayoutId.RU_JCUKEN.next())
        assertEquals(LayoutId.US_QWERTY, LayoutId.NORDIC.next())
        assertEquals(LayoutId.RU_JCUKEN, LayoutId.US_QWERTY.next())

        assertEquals(LayoutId.RU_JCUKEN, LayoutId.fromCode("RU_JCUKEN"))
        assertEquals(LayoutId.NORDIC, LayoutId.fromCode(" nordic "))
        assertNull(LayoutId.fromCode("emoji_layout"))
    }

    @Test
    fun `BUG-06 space key renders with an empty label instead of layout name`() {
        val spaceKey = KeySpec(id = "test_space", action = KeyAction.Space, splitSide = SplitSide.LEFT)
        LayoutId.entries.forEach { layoutId ->
            assertEquals("", spaceKey.displayLabel(shifted = false, symbolsActive = false, layoutId = layoutId))
            assertEquals("", spaceKey.displayLabel(shifted = true, symbolsActive = true, layoutId = layoutId))
        }
    }
}
