package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ToolbarLayoutTest {
    @Test fun enterAndNewlineAreDistinctKeysThatCanShareASavedRow() {
        val catalog = ToolbarLayout.catalog(emptyList(), emptyList())
        val keys = listOf(ToolbarKey.ENTER, ToolbarKey.NEWLINE)
        assertTrue(keys.all(ToolbarPalette.KEYS::includes))
        assertNotEquals(ToolbarKey.ENTER.icon, ToolbarKey.NEWLINE.icon)
        val row = ToolbarRow("input", keys.map { it.id })
        val saved = ToolbarLayout.decode(ToolbarLayout.encode(listOf(row)))
        assertEquals(keys, saved.single().buttons.map(catalog::getValue))
        assertEquals("\n", ToolbarEnterAction.NEWLINE.input)
        assertEquals("\r", ToolbarEnterAction.ENTER.input)
        assertEquals("\r", ToolbarEnterAction.SEND.input)
    }

    @Test fun dedicatedNewlineKeepsEnterFixedAcrossRowsAndFnMenu() {
        val program = ProgramIdentity.resolve(listOf("codex"))
        val rows = ToolbarLayout.defaultRows + ToolbarRow("extra", listOf("newline"))
        val menu = listOf(FnMenuSection("input", "Input", listOf("newline")))
        for (submits in listOf(true, false)) {
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(true, submits, program, rows))
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(true, submits, program, ToolbarLayout.defaultRows, menu))
        }
        assertEquals(ToolbarEnterAction.NEWLINE, ToolbarEnterAction.resolve(true, true, program, ToolbarLayout.defaultRows, FnMenuLayout.defaults))
    }

    @Test fun complementaryEnterIsOptInAndRequiresAKnownSupportedProgram() {
        for (name in listOf("claude", "codex", "opencode", "pi")) {
            val program = ProgramIdentity.resolve(listOf(name))
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(false, true, program))
            assertEquals(ToolbarEnterAction.NEWLINE, ToolbarEnterAction.resolve(true, true, program))
            assertEquals(ToolbarEnterAction.SEND, ToolbarEnterAction.resolve(true, false, program))
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(true, true, program.copy(pending = true)))
        }
        for (program in listOf(null, ProgramIdentity.resolve(listOf("fish")), ProgramIdentity.resolve(listOf("vim")))) {
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(true, true, program))
            assertEquals(ToolbarEnterAction.ENTER, ToolbarEnterAction.resolve(true, false, program))
        }
    }

    @Test fun oldInstallKeepsItsToolbarAndEmptyIsExplicit() {
        assertEquals(ToolbarLayout.defaultRows, ToolbarLayout.decode(null))
        assertTrue(ToolbarLayout.decode("").single().buttons.isEmpty())
        assertEquals(ToolbarLayout.defaultRows, ToolbarLayout.decode("unknown"))
        assertEquals(ToolbarLayout.defaultRows, ToolbarLayout.decode("[invalid"))
    }

    @Test fun legacyMigrationFiltersUnknownDuplicateAndExcessKeys() {
        val all = ToolbarKey.entries.map { it.id }
        assertEquals(all.take(ToolbarLayout.MAX_KEYS), ToolbarLayout.decode(all.joinToString(",") + ",escape,unknown").single().buttons)
        assertEquals(listOf(ToolbarKey.PASTE.id), ToolbarLayout.decode("paste,unknown,paste").single().buttons)
    }

    @Test fun mixedRowsRoundTripInOrderWithEmptyRowsAndRepeatedButtonsAcrossRows() {
        val shortcut = ToolbarButton.Shortcut(ControlShortcut("Switch, \"next\"", "w + n"))
        val macro = ToolbarButton.Macro(FnMacro("build", "Build", "task build<Enter>"))
        val catalog = ToolbarLayout.catalog(listOf(shortcut.shortcut), listOf(macro.macro))
        val rows = listOf(
            ToolbarRow("new"),
            ToolbarRow("mixed", listOf(ToolbarKey.ESCAPE.id, shortcut.id, macro.id)),
            ToolbarLayout.defaultRows.single(),
        )
        val reordered = ToolbarLayout.move(rows, 1, 1)
        val restored = ToolbarLayout.decode(ToolbarLayout.encode(reordered))
        assertEquals(listOf(rows[0], rows[2], rows[1]), restored)
        assertEquals(listOf(ToolbarKey.ESCAPE, shortcut, macro), restored.last().buttons.map(catalog::get))
    }

    @Test fun savedRowsEnforceTheSlotLimitIndependently() {
        val all = ToolbarKey.entries.map { it.id }
        val rows = listOf(ToolbarRow("top", listOf(all.first()) + all), ToolbarRow("bottom", all.reversed()))
        assertEquals(
            listOf(all, all.reversed()).map { it.take(ToolbarLayout.MAX_KEYS) },
            ToolbarLayout.decode(ToolbarLayout.encode(rows)).map { it.buttons },
        )
    }
    @Test fun replacingWithAnExistingKeySwapsWithoutLosingAnotherKey() {
        val before=listOf(ToolbarKey.ESCAPE,ToolbarKey.TAB,ToolbarKey.ENTER)
        assertEquals(listOf(ToolbarKey.ENTER,ToolbarKey.TAB,ToolbarKey.ESCAPE),ToolbarLayout.assign(before,0,ToolbarKey.ENTER))
        assertEquals(listOf(ToolbarKey.ESCAPE,ToolbarKey.PASTE,ToolbarKey.ENTER),ToolbarLayout.assign(before,1,ToolbarKey.PASTE))
        assertEquals(before,ToolbarLayout.assign(before,3,ToolbarKey.ESCAPE))
        assertEquals(ToolbarLayout.defaults+ToolbarKey.ALT,ToolbarLayout.assign(ToolbarLayout.defaults+ToolbarKey.ALT,ToolbarLayout.MAX_KEYS,ToolbarKey.PASTE))
    }
    @Test fun reorderKeepsEveryKeyAndCannotCrossEdges() {
        val before=listOf(ToolbarKey.ESCAPE,ToolbarKey.PASTE,ToolbarKey.ENTER)
        assertEquals(listOf(ToolbarKey.PASTE,ToolbarKey.ESCAPE,ToolbarKey.ENTER),ToolbarLayout.move(before,1,-1))
        assertEquals(before,ToolbarLayout.move(before,0,-1))
        assertEquals(before,ToolbarLayout.move(before,2,1))
    }
    @Test fun draggingMovesInsertsOrReplacesWithoutExceedingTheLimit() {
        assertEquals(listOf(ToolbarKey.CONTROL,ToolbarKey.SHIFT,ToolbarKey.ESCAPE)+ToolbarLayout.defaults.drop(3),ToolbarLayout.drop(ToolbarLayout.defaults,ToolbarKey.ESCAPE,2))
        val short=listOf(ToolbarKey.ESCAPE,ToolbarKey.ENTER)
        assertEquals(listOf(ToolbarKey.ESCAPE,ToolbarKey.ENTER,ToolbarKey.PASTE),ToolbarLayout.drop(short,ToolbarKey.PASTE,2))
        val replaced=ToolbarLayout.drop(ToolbarLayout.defaults+ToolbarKey.ALT,ToolbarKey.PASTE,3)
        assertEquals(ToolbarLayout.MAX_KEYS,replaced.size);assertEquals(ToolbarKey.PASTE,replaced[3]);assertFalse(ToolbarKey.TAB in replaced)
    }
    @Test fun railFillsAvailableWidthWhenKeysFitAndScrollsOnlyOnOverflow() {
        val defaultKeys = ToolbarLayout.defaults
        // 360 and 390 dp portrait, minus the outer padding.
        assertFalse(ToolbarRailLayout.plan(defaultKeys, availableWidthDp = 346f).scrollable)
        assertFalse(ToolbarRailLayout.plan(ToolbarLayout.addActions(ToolbarLayout.oldDefaultRows).single().buttons
            .map(ToolbarLayout.catalog(emptyList(), emptyList())::getValue), availableWidthDp = 376f).scrollable)
        assertTrue(ToolbarRailLayout.plan(defaultKeys, availableWidthDp = 376f, fontScale = 1.3f).scrollable)
        assertFalse(ToolbarRailLayout.plan(defaultKeys.take(3), availableWidthDp = 220f).scrollable)
        assertTrue(ToolbarRailLayout.plan(defaultKeys, availableWidthDp = 306f).scrollable)
        // Equal shares of a row with room to spare can still be too narrow for "Ctrl".
        assertTrue(ToolbarRailLayout.plan(defaultKeys.take(7), availableWidthDp = 340f, fontScale = 1.5f).scrollable)
        assertFalse(ToolbarRailLayout.plan(emptyList(), availableWidthDp = 0f).scrollable)
        assertEquals("Esc", ToolbarKey.ESCAPE.keyCap)
        assertFalse(ToolbarKey.ESCAPE.showsIcon)
        assertEquals("Ctrl", ToolbarKey.CONTROL.keyCap)
        assertEquals("Alt", ToolbarKey.ALT.keyCap)
        assertTrue(ToolbarKey.TAB.showsIcon)
        assertEquals(ChromeIcon.TAB_KEY, ToolbarKey.TAB.icon)
        assertEquals("PgUp", ToolbarKey.PAGE_UP.keyCap)
        assertEquals("^C", ToolbarKey.CTRL_C.keyCap)
    }

    @Test fun trailingActionsStayInPlaceWhileAnOverfullRowScrolls() {
        fun pinned(vararg keys: ToolbarKey) = ToolbarRailLayout.plan(keys.toList(), availableWidthDp = 60f).pinned
        assertEquals(3, ToolbarRailLayout.plan(ToolbarLayout.defaults, availableWidthDp = 306f).pinned)
        assertEquals(1, pinned(ToolbarKey.FN, ToolbarKey.TAB, ToolbarKey.KEYBOARD))
        assertEquals(0, pinned(ToolbarKey.KEYBOARD, ToolbarKey.TAB, ToolbarKey.ENTER))
        assertEquals(0, pinned(ToolbarKey.WRITE, ToolbarKey.FN, ToolbarKey.KEYBOARD))
    }

    @Test fun olderLayoutsGainTheButtonsThatUsedToBeFixed() {
        val actions = listOf("write", "fn", "keyboard")
        val full = ToolbarLayout.oldDefaultRows.single().buttons
        assertEquals(full + actions, ToolbarLayout.addActions(ToolbarLayout.oldDefaultRows).single().buttons)
        // They were drawn beside the last row that had buttons.
        val rows = listOf(ToolbarRow("top", listOf("tab")), ToolbarRow("bottom", full), ToolbarRow("empty"))
        assertEquals(listOf(listOf("tab"), full + actions, emptyList()), ToolbarLayout.addActions(rows).map { it.buttons })
        assertEquals(actions, ToolbarLayout.addActions(listOf(ToolbarRow("only"))).single().buttons)
        // A prompt button you already placed is not added again.
        assertEquals(listOf("write", "tab", "fn", "keyboard"),
            ToolbarLayout.addActions(listOf(ToolbarRow("only", listOf("write", "tab")))).single().buttons)
        assertEquals(listOf("tab", "fn", "keyboard"),
            ToolbarLayout.addActions(listOf(ToolbarRow("only", listOf("tab"))), fnMenu = setOf("write")).single().buttons)
    }

    @Test fun aLongLabelDoesNotForceTheWholeRowToScrollWhenTheButtonsFit() {
        val macro = ToolbarButton.Macro(FnMacro("status", "Check status", "git status<Enter>"))
        val buttons = listOf(ToolbarKey.TAB, macro, ToolbarKey.F1, ToolbarKey.F2, ToolbarKey.F3)
        assertFalse(ToolbarRailLayout.plan(buttons, availableWidthDp = 300f).scrollable)
        assertTrue(ToolbarRailLayout.plan(buttons, availableWidthDp = 220f).scrollable)
    }

    @Test fun symbolsHaveLiteralKeyCapsAndRoundTripSeparatelyFromNamedKeys() {
        val catalog = ToolbarLayout.catalog(emptyList(), emptyList())
        val symbols = catalog.values.filter(ToolbarPalette.SYMBOLS::includes)
        val expected = ('!'..'~').filterNot { it.isLetterOrDigit() || it == ',' || it == '.' }
        assertEquals(expected, symbols.map { it.keyCap.single() }.sorted())
        assertEquals(ToolbarKey.FORWARD_SLASH, symbols.first())
        for (button in symbols) {
            assertEquals(listOf(ToolbarPalette.SYMBOLS), ToolbarPalette.entries.filter { it.includes(button) })
            assertTrue(button.label.length > 1)
            assertEquals(button.keyCap, (button as ToolbarKey).symbol)
            assertFalse(button in ToolbarLayout.defaults)
        }
        val rows = symbols.chunked(ToolbarLayout.MAX_KEYS).mapIndexed { index, buttons ->
            ToolbarRow("symbols-$index", buttons.map { it.id })
        }
        val restored = ToolbarLayout.decode(ToolbarLayout.encode(rows))
        assertEquals(symbols, restored.flatMap { it.buttons }.map(catalog::getValue))
    }

    @Test fun slashUsesNormalTerminalModifiers() {
        val slash = requireNotNull(ToolbarKey.FORWARD_SLASH.symbol)
        assertEquals("/", TerminalInput.modified(slash, control = false, alt = false))
        assertEquals("?", TerminalInput.modified(slash, control = false, alt = false, shift = true))
        assertEquals(TerminalInput.CTRL_SLASH, TerminalInput.modified(slash, control = true, alt = false))
        assertEquals("\u001b/", TerminalInput.modified(slash, control = false, alt = true))
    }

    @Test fun functionsCategorySeparatesPaneFunctionsFromKeysAndArrowsHasConciseLabel() {
        val shortcut = ToolbarButton.Shortcut(ControlShortcut("Switch pane", "w + w"))
        val macro = ToolbarButton.Macro(FnMacro("status", "Status", "git status<Enter>"))
        val catalog = ToolbarLayout.catalog(listOf(shortcut.shortcut), listOf(macro.macro)).values

        assertEquals("Arrows", ToolbarKey.ARROWS.label)
        assertEquals(
            listOf(ToolbarKey.WRITE, ToolbarKey.FN, ToolbarKey.KEYBOARD, ToolbarKey.PASTE, ToolbarKey.ATTACH_FILE, ToolbarKey.ATTACH_IMAGE, ToolbarKey.COPY_VIEWPORT),
            catalog.filter(ToolbarPalette.FUNCTIONS::includes),
        )
        assertTrue(ToolbarKey.ARROWS in catalog.filter(ToolbarPalette.KEYS::includes))
        assertTrue(listOf(ToolbarKey.PASTE, ToolbarKey.ATTACH_FILE, ToolbarKey.ATTACH_IMAGE, ToolbarKey.COPY_VIEWPORT)
            .none(ToolbarPalette.KEYS::includes))
        assertTrue(ToolbarPalette.SHORTCUTS.includes(ToolbarKey.CTRL_C))
        assertTrue(ToolbarPalette.SHORTCUTS.includes(shortcut))
        assertTrue(ToolbarPalette.MACROS.includes(macro))

        val functionRow = ToolbarRow("fn", listOf(
            ToolbarKey.PASTE.id, ToolbarKey.ATTACH_FILE.id, ToolbarKey.ATTACH_IMAGE.id, ToolbarKey.COPY_VIEWPORT.id,
        ))
        assertEquals(listOf(functionRow), ToolbarLayout.decode(ToolbarLayout.encode(listOf(functionRow))))
    }

}
