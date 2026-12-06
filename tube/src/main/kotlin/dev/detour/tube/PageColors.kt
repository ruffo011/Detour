package dev.detour.tube

/** The page background the app's own bars copy. Pure; unit-tested. (Same as Detour Social's.) */
object PageColors {
    /** YouTube's page background in dark mode: the default until a page reports its own. */
    const val YOUTUBE_DARK: Int = 0xFF0F0F0F.toInt()

    /** "#rrggbb" from the page script, opaque; anything else is ignored. */
    fun parse(hex: String): Int? {
        if (!Regex("#[0-9a-fA-F]{6}").matches(hex)) return null
        return (0xFF shl 24) or hex.substring(1).toInt(16)
    }

    /** Dark enough for white text (perceived brightness below the midpoint). */
    fun isDark(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000 < 128
    }
}
