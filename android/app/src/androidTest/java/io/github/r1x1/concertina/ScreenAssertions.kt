package io.github.r1x1.concertina
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
internal fun SemanticsNodeInteraction.assertDrawerTitleTypography() =
    assertDrawerTypography(20.sp,26.sp,FontWeight.Medium)

internal fun SemanticsNodeInteraction.assertPaneTitleTypography() =
    assertDrawerTypography(16.sp,22.sp,FontWeight.Medium)

internal fun SemanticsNodeInteraction.assertPaneDetailTypography() =
    assertDrawerTypography(14.sp,20.sp,FontWeight.Normal)

private fun SemanticsNodeInteraction.assertDrawerTypography(
    size: androidx.compose.ui.unit.TextUnit,lineHeight: androidx.compose.ui.unit.TextUnit,weight: FontWeight,
) {
    val layouts=mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) {get->assertTrue(get(layouts))}
    val style=layouts.single().layoutInput.style
    assertEquals(size,style.fontSize)
    assertEquals(lineHeight,style.lineHeight)
    assertEquals(weight,style.fontWeight ?: FontWeight.Normal)
}

internal fun SemanticsNodeInteraction.swipeForSwitcherActions()=performTouchInput {swipeLeft()}

internal fun SemanticsNodeInteraction.screenBounds(): android.graphics.Rect {
    val node=assertIsDisplayed().fetchSemanticsNode()
    val at=node.positionOnScreen
    val left=Math.round(at.x)
    val top=Math.round(at.y)
    return android.graphics.Rect(left,top,left+node.size.width,top+node.size.height)
}
