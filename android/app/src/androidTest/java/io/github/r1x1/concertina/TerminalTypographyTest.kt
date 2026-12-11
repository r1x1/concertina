package io.github.r1x1.concertina

import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalTypographyTest {
    @Test fun gridFollowsEveryFontSizeEvenWhenTheColumnWidthRoundsToTheSamePixel() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext)
            view.layout(0,0,600,900)
            val fonts=TerminalFonts(instrumentation.targetContext)
            val paint=Paint()
            for(step in 80..140) {
                val size=step/10f
                view.textSp=size
                val metrics=fonts.configure(paint,size)
                assertEquals("Grid at ${size}sp",(600/metrics.cellWidth).toInt() to (900/metrics.cellHeight).toInt(),view.dimensions)
            }
        }
    }
    @Test fun nerdIconsArePresentAndUseTheSameSingleCellAdvanceAsText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val paint = Paint()
        val glyphs = listOf(0xe0a0, 0xe0b0, 0xf07b, 0xf120, 0xe7a8, 0xf031d).map { String(Character.toChars(it)) }
        for (composite in listOf(true, false)) {
            val fonts = TerminalFonts(context, composite)
            for (size in listOf(8f, 10f, 10.5f, 11.5f, 12f, 14f, 16f, 18f, 20f)) {
                val grid = fonts.configure(paint, size)
                for (glyph in glyphs) {
                    for (style in 0..3) {
                        paint.typeface = fonts.typefaceFor(style, glyph)
                        assertTrue("Missing Nerd Font glyph ${glyph.codePointAt(0).toString(16)}, style=$style, composite=$composite", paint.hasGlyph(glyph))
                        assertEquals("Nerd glyph advance at $size sp", grid.cellWidth, paint.measureText(glyph), 0.03f)
                    }
                }
            }
        }
    }
    @Test fun bundledStylesKeepAsciiOnAnExactPixelGridAtEverySupportedSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fonts = TerminalFonts(context)
        val paint = Paint()
        for (size in listOf(8f, 10f, 10.5f, 11.5f, 12f, 14f, 16f, 18f, 20f)) {
            val grid = fonts.configure(paint, size)
            assertEquals(grid.cellWidth.toInt().toFloat(), grid.cellWidth, 0f)
            assertTrue(grid.cellHeight > 0f && grid.baseline in 0f..grid.cellHeight)
            for (style in listOf(fonts.regular, fonts.bold, fonts.italic, fonts.boldItalic)) {
                paint.typeface = style
                for (code in 32..126) assertEquals("ASCII $code at $size sp", grid.cellWidth, paint.measureText(code.toChar().toString()), 0.02f)
                assertEquals(80f * grid.cellWidth, paint.measureText("iW@0 ".repeat(16)), 0.15f)
            }
        }
        fonts.configure(paint, 10f)
        paint.typeface = fonts.regular
        assertTrue(paint.hasGlyph("λ")); assertTrue(paint.hasGlyph("│")); assertTrue(paint.hasGlyph("❯"))
        val oem = Paint().apply { typeface = Typeface.create("monospace", Typeface.NORMAL); textSize = paint.textSize }
        Log.i("ConcertinaTypography", "OEM advances M=${oem.measureText("M")} i=${oem.measureText("i")}; bundled M=${paint.measureText("M")} i=${paint.measureText("i")}")
    }
}
