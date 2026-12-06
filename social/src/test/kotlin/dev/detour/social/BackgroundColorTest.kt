package dev.detour.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundColorTest {
    @Test
    fun parsesThePageColor() {
        assertEquals(0xFF0C1014.toInt(), PageColors.parse("#0c1014"))
        assertEquals(0xFFFFFFFF.toInt(), PageColors.parse("#FFFFFF"))
    }

    @Test
    fun ignoresAnythingElse() {
        assertNull(PageColors.parse("0c1014"))
        assertNull(PageColors.parse("#0c10"))
        assertNull(PageColors.parse("#0c1014ff"))
        assertNull(PageColors.parse("red"))
    }

    @Test
    fun picksTextContrast() {
        assertTrue(PageColors.isDark(0xFF0C1014.toInt())) // Instagram dark: white text
        assertTrue(PageColors.isDark(0xFF000000.toInt())) // story viewer
        assertFalse(PageColors.isDark(0xFFFFFFFF.toInt())) // Instagram light: black text
    }
}
