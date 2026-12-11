package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class FnMenuLayoutTest {
    private val catalog = ToolbarLayout.catalog(ControlShortcutConfig.defaults, FnMacroConfig.defaults).keys

    @Test fun migrationPreservesHiddenKeysOptionalEnterAndOnlyEnabledMacros() {
        assertEquals(FnMenuLayout.defaults, FnMenuLayout.migrate(emptySet(), ToolbarLayout.defaultRows, null, catalog))
        val macros = """[{"id":"codex","enabled":true},{"id":"claude"},{"id":"gone","enabled":true}]"""
        val sections = FnMenuLayout.migrate(setOf("f3", "home"), emptyList(), macros, catalog)
        assertEquals(listOf("Navigation", "Function keys", "Input", "Macros"), sections.map { it.title })
        assertEquals("end", sections[0].buttons.first())
        assertFalse("f3" in sections[1].buttons)
        assertEquals(listOf("enter", "macro:codex"), sections.takeLast(2).flatMap { it.buttons })
    }

    @Test fun orderedSectionsAndLongListsRoundTripIncludingEmptyMenus() {
        val ids = (0..999).map { "macro:$it" } + catalog.reversed()
        val menu = listOf(FnMenuSection("custom", "Build & test", ids), FnMenuSection("empty", "Empty"))
        assertEquals(menu, FnMenuLayout.decode(FnMenuLayout.encode(menu), ids.toSet()))
        assertTrue(FnMenuLayout.decode("[]", catalog).isEmpty())
        assertEquals(FnMenuLayout.defaults, FnMenuLayout.decode("broken", catalog))
    }

    @Test fun removingAndMovingButtonsPreservesOrderAndPrunesStaleIds() {
        val raw = listOf(
            FnMenuSection("a", "First", listOf("home", "macro:gone", "macro:pi", "home")),
            FnMenuSection("b", "Second", listOf("home", "paste", "shortcut:^C")),
        )
        val menu = FnMenuLayout.decode(FnMenuLayout.encode(raw), catalog)
        assertEquals(listOf("home", "macro:pi"), menu.first().buttons)
        assertEquals(listOf("paste", "shortcut:^C"), menu.last().buttons)
        val moved = FnMenuLayout.place(menu, "macro:pi", "b")
        assertEquals(listOf("home"), moved.first().buttons)
        assertEquals(listOf("paste", "shortcut:^C", "macro:pi"), moved.last().buttons)
        assertTrue(FnMenuLayout.place(moved, "home", null).first().buttons.isEmpty())
    }
}
