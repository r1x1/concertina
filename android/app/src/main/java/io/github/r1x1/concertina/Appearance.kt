package io.github.r1x1.concertina

import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.pow

enum class Appearance(internal val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark"),
}

data class TerminalPalette(val dark: Boolean, val background: Int, val foreground: Int, val accent: Int, val ansi: List<Int>, val cursorText: Int = 0xffffffff.toInt()) {
    fun foreground(cell: TerminalCell): Int = when {
        cell.attributes and 128 != 0 -> foreground
        cell.attributes and 512 != 0 -> ansi.getOrNull((cell.attributes ushr 11) and 255) ?: cell.foreground
        else -> cell.foreground
    }
    fun background(cell: TerminalCell): Int = when {
        cell.attributes and 256 != 0 -> background
        cell.attributes and 1024 != 0 -> ansi.getOrNull((cell.attributes ushr 19) and 255) ?: cell.background
        else -> cell.background
    }
    companion object {
        private fun rgb(value: Long) = (0xff000000 or value).toInt()
        val Dark = TerminalPalette(true,rgb(0x191919),rgb(0xe5e5e5),rgb(0xd1d1d1),
            listOf(0x191919,0xe79288,0x91c191,0xd8bc7f,0x94afde,0xc89cce,0x7cc1be,0xc7c7c7,
                0x848484,0xfab5ac,0xb0d9b0,0xe9d4a1,0xb4caf1,0xe0bce5,0xa0d9d6,0xf4f4f4).map {rgb(it.toLong())},rgb(0x191919))
        val Light = TerminalPalette(false,rgb(0xe3dac8),rgb(0x111111),rgb(0x3a3a3a),
            listOf(0xe3dac8,0x732823,0x164b1c,0x543d00,0x224075,0x5c2f63,0x004948,0x2a2a2a,
                0x595959,0x4e1512,0x07300c,0x372700,0x122850,0x3e1c44,0x012f2e,0x080808).map {rgb(it.toLong())},rgb(0xe3dac8))
    }
}
internal val LocalTerminalPalette = staticCompositionLocalOf { TerminalPalette.Dark }

/** Keep text readable where a theme color meets a color pinned by the terminal program. */
internal class TerminalTextColors {
    private val adjustedColors = HashMap<Long, Int>()

    fun foreground(palette: TerminalPalette, cell: TerminalCell): Int {
        val inverse = cell.attributes and 8 != 0
        val text = if (inverse) palette.background(cell) else palette.foreground(cell)
        val foregroundFollowsTheme = cell.attributes and 128 != 0 ||
            cell.attributes and 512 != 0 && ((cell.attributes ushr 11) and 255) < palette.ansi.size
        val backgroundFollowsTheme = cell.attributes and 256 != 0 ||
            cell.attributes and 1024 != 0 && ((cell.attributes ushr 19) and 255) < palette.ansi.size
        if (foregroundFollowsTheme == backgroundFollowsTheme) return text

        val surface = if (inverse) palette.foreground(cell) else palette.background(cell)
        val key = (text.toLong() shl 32) or (surface.toLong() and 0xffffffffL)
        adjustedColors[key]?.let { return it }
        val adjusted = readableColor(text, surface)
        if (adjustedColors.size >= 512) adjustedColors.clear()
        adjustedColors[key] = adjusted
        return adjusted
    }

    private fun readableColor(text: Int, surface: Int): Int {
        val surfaceLuminance = luminance(surface)
        if (contrast(luminance(text), surfaceLuminance) >= MIN_CONTRAST) return text
        val toward = if (contrast(0.0, surfaceLuminance) >= contrast(1.0, surfaceLuminance)) 0 else 255
        var low = 1
        var high = 255
        while (low < high) {
            val amount = (low + high) / 2
            val candidate = blend(text, toward, amount)
            if (contrast(luminance(candidate), surfaceLuminance) >= MIN_CONTRAST) high = amount else low = amount + 1
        }
        return blend(text, toward, low)
    }

    private fun blend(color: Int, toward: Int, amount: Int): Int {
        fun mix(shift: Int) = (((color ushr shift) and 255) * (255 - amount) + toward * amount + 127) / 255
        return (color and 0xff000000.toInt()) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private companion object {
        const val MIN_CONTRAST = 4.5
        val linear = DoubleArray(256) { channel ->
            val value = channel / 255.0
            if (value <= .04045) value / 12.92 else ((value + .055) / 1.055).pow(2.4)
        }
        fun luminance(color: Int) =
            .2126 * linear[(color ushr 16) and 255] + .7152 * linear[(color ushr 8) and 255] + .0722 * linear[color and 255]

        fun contrast(first: Double, second: Double) =
            (maxOf(first, second) + .05) / (minOf(first, second) + .05)
    }
}
