package io.github.r1x1.concertina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelsTest {
    @Test fun commandErrorsFollowTheOperationEvenWhenMessagesAreIdentical() {
        fun failed(command: String) = AppState.parse(
            """{"phase":"connected","error":"Request failed","errorCommand":"$command"}"""
        )
        for (command in listOf("input", "take", "resize", "scroll", "")) {
            assertTrue(failed(command).showCommandError(browsing = false))
            assertFalse(failed(command).showCommandError(browsing = true))
        }
        for (command in listOf("rename_tab", "move_pane", "transfer_tab", "refresh")) {
            assertTrue(failed(command).showCommandError(browsing = true))
            assertFalse(failed(command).showCommandError(browsing = false))
        }
        assertTrue(failed("session").showCommandError(browsing = true))
        assertFalse(failed("session").copy(selectedBlock = "current").showCommandError(browsing = true))
        assertTrue(failed("").copy(awaitingPaneSelection = true).showCommandError(browsing = true))
        for (browsing in listOf(true, false)) {
            assertTrue(failed("undo_close").showCommandError(browsing))
            assertFalse(failed("refresh").copy(phase = "error").showCommandError(browsing))
            assertFalse(failed("rename_session").showCommandError(browsing))
            assertFalse(failed("close_session").showCommandError(browsing))
        }
    }

    @Test fun sessionFeedbackIdentifiesTheTargetAndIgnoresUnrelatedErrors() {
        val target = SessionTarget(ServerProfile("a", "Desktop", ""), SessionItem("s", "Work"))
        val rename = RexModel.SessionAction(target, "Updated")
        val close = RexModel.SessionAction(target)
        val failure = AppState(phase = "connected", error = "Denied", errorCommand = "rename_session")
        assertTrue(rename.failed(failure))
        assertFalse(close.failed(failure))
        assertFalse(rename.failed(failure.copy(errorCommand = "input")))
        assertTrue(close.failed(failure.copy(errorCommand = "close_session")))
        val notice = rename.failure(failure.error)
        assertEquals("Couldn’t rename Work on Desktop", notice.title)
        assertEquals("Denied", notice.detail)
        val move = RexModel.SessionAction(target, edit = TerminalEdit("move_tab", "w", "w", "Logs"))
        assertTrue(move.failed(failure.copy(errorCommand = "edit_session_terminal")))
        assertEquals("Couldn’t move Logs on Desktop", move.failure("Denied").title)
    }

    @Test fun pasteRejectionIsExplicitAndClearsOnTheNextNormalUpdate() {
        val clipboard = AppState.parse("""{"phase":"connected","pasteRejected":true}""")
        assertTrue(clipboard.pasteRejected)
        assertNull(clipboard.rejectedPromptId)
        val prompt = AppState.parse("""{"phase":"connected","pasteRejected":true,"rejectedPromptId":42}""")
        assertEquals(42L, prompt.rejectedPromptId)
        val normal = AppState.parse("""{"phase":"connected"}""")
        assertFalse(normal.pasteRejected)
        assertNull(normal.rejectedPromptId)
    }

    @Test fun semanticInputRequiresLiveInputMetadataAndTheBottomViewport() {
        val cells=listOf(TerminalCell(0,1,"",-1,0,1 shl 30,1))
        val screen=TerminalScreen(20,4,0,1,-1,0,cells,TerminalScroll(4,0,4),inputFlags=48)
        assertTrue(screen.hasSemanticPrompt)
        assertTrue(screen.isSemanticInputRow(1))
        assertFalse(screen.isSemanticInputRow(0))
        assertFalse(screen.isSemanticInputRow(-1))
        assertFalse(screen.copy(inputFlags=32).isSemanticInputRow(1))
        assertFalse(screen.copy(scroll=TerminalScroll(20,0,4)).isSemanticInputRow(1))
        assertFalse(screen.copy(inputFlags=0).hasSemanticPrompt)
    }

    @Test fun parsesWideCellsAndColorWithoutDuplicatingTheSpacer() {
        val screen = TerminalScreen.parse(JSONObject("""{"columns":4,"rows":1,"cursor":[3,0],"foreground":16777215,"background":0,"cells":[[0,0,"A",16777215,0,0,1],[1,0,"🦀",16777215,0,1,2],[2,0,"",16777215,0,0,0],[3,0,"",16777215,0,0,1]]}"""))
        assertEquals("A🦀", screen.plainText())
        assertEquals(-1, screen.foreground)
        assertEquals(0xff000000.toInt(), screen.background)
        assertEquals(3, screen.cursorX)
    }
    @Test fun controlAndAltProduceTerminalInput() {
        assertEquals("\u0003", TerminalInput.modified("c", control = true, alt = false))
        assertEquals("\u001f", TerminalInput.modified("/", control = true, alt = false))
        assertEquals("\u001b\u001f", TerminalInput.modified("/", control = true, alt = true))
        assertEquals("/", TerminalInput.modified("/", control = false, alt = false))
        assertEquals("\u001bx", TerminalInput.modified("x", control = false, alt = true))
        assertEquals("λ🦀", TerminalInput.modified("λ🦀", control = false, alt = false))
        assertEquals("\u001b[A", TerminalInput.key("up"))
        assertEquals("\r", TerminalInput.key("enter"))
        assertEquals(TerminalInput.SHIFT_ENTER, TerminalInput.key("enter", shift=true))
        assertEquals(TerminalInput.SHIFT_ENTER, TerminalInput.modified("\r", control=false, alt=false, shift=true))
    }
    @Test fun parsesHistoryViewportAndKeepsOldFramesCompatible() {
        val screen=TerminalScreen.parse(JSONObject("""{"columns":2,"rows":2,"foreground":0,"background":0,"cells":[],"scrollbar":[100,25,20]}"""))
        assertEquals(80L,screen.scroll.available)
        assertEquals(55L,screen.scroll.below)
        assertEquals(0L,TerminalScroll().available)
        assertEquals("\u001b[5~",TerminalInput.key("pageup"))
    }
    @Test fun disconnectedStateAllowsMissingOptionalCollections() {
        val state = AppState.parse("""{"revision":1,"phase":"disconnected"}""")
        assertFalse(state.connected)
        assertTrue(state.sessions.isEmpty())
        assertNull(state.screen)
    }
    @Test fun functionKeysUseTheStandardTerminalSequences() {
        val expected=listOf("OP","OQ","OR","OS","[15~","[17~","[18~","[19~","[20~","[21~","[23~","[24~")
        for ((index,sequence) in expected.withIndex()) assertEquals("\u001b$sequence",TerminalInput.key("f${index+1}"))
        assertEquals("\u001b[2~",TerminalInput.key("insert"))
    }

    @Test fun shiftAndCombinedModifiersUseTerminalKeyParameters() {
        assertEquals("\u001b[1;2D",TerminalInput.modified(TerminalInput.key("left"),false,false,true))
        assertEquals("\u001b[1;6C",TerminalInput.key("right",control=true,shift=true))
        assertEquals("\u001b[1;8A",TerminalInput.key("up",control=true,alt=true,shift=true))
        assertEquals("\u001b[Z",TerminalInput.key("tab",shift=true))
        assertEquals("\u001b[13;5u",TerminalInput.key("enter",control=true))
        assertEquals("\u001b[13;6u",TerminalInput.modified("\r",true,false,true))
        assertEquals("\u001b\r",TerminalInput.key("enter",alt=true))
        assertEquals("\u001b[9;5u",TerminalInput.key("tab",control=true))
        assertEquals("\u001b[9;6u",TerminalInput.key("tab",control=true,shift=true))
        assertEquals("\u001b[127;3u",TerminalInput.modified("\u007f",false,true))
        assertEquals("\b",TerminalInput.key("backspace",control=true))
        assertEquals("\u0000",TerminalInput.modified(" ",true,false))
        assertEquals("\u001b\u0000",TerminalInput.modified(" ",true,true))
        assertEquals("\u001b[15;2~",TerminalInput.key("f5",shift=true))
        assertEquals("\u001b[1;2P",TerminalInput.key("f1",shift=true))
        assertEquals("\u001b[3;6~",TerminalInput.key("delete",control=true,shift=true))
        assertEquals("A!_?",TerminalInput.modified("a1-/",false,false,true))
        assertEquals("\u001b[1;2D",TerminalInput.modified("\u001b[1;2D",false,false,false))
    }
    @Test fun modifierTapIsOneShotWhileHoldSurvivesRepeatedKeysAndCancelClearsIt() {
        val tapped=ModifierKeyState().press().release()
        assertTrue(tapped.active);assertFalse(tapped.consume().active)
        assertFalse(tapped.press().release().active)
        val held=ModifierKeyState().press().consume().consume()
        assertTrue(held.active);assertFalse(held.release().active)
        assertFalse(ModifierKeyState().press().release(cancelled=true).active)
        assertFalse(tapped.press().release(cancelled=true).active)
        assertFalse("A late finger-up after navigation must not relatch a modifier",ModifierKeyState().release().active)
    }

    @Test fun keyboardEnterSubmitsOnlyWhenEnabledAndPastedNewlinesStayLineFeeds() {
        assertEquals("\n",TerminalInput.imeKeys("\n",false))
        assertEquals("\r",TerminalInput.imeKeys("\n",true))
        assertEquals("a\nb",TerminalInput.imeKeys("a\nb",true))
        assertEquals("\n\n",TerminalInput.imeKeys("\n\n",true))
        assertEquals("x",TerminalInput.imeKeys("x",true))
        // Toolbar Shift with the keyboard's Enter is a real Shift+Enter.
        assertEquals(TerminalInput.SHIFT_ENTER,TerminalInput.modified(TerminalInput.imeKeys("\n",true),false,false,true))
    }

    @Test fun uploadsKeepTheFileNameAndFallBackWhenItIsMissing() {
        val png=byteArrayOf(0x89.toByte(),80,78,71,13,10,26,10,0,0,0,0)
        assertEquals("report.pdf",uploadName("report.pdf",ByteArray(0)))
        assertEquals("notes.txt",uploadName("dir/sub/notes.txt",ByteArray(0)))
        assertEquals("ab.zip",uploadName("a\u0000b\n.zip",ByteArray(0)))
        assertEquals("image.png",uploadName(null,png))
        assertEquals("image.png",uploadName("  ",png))
        assertEquals("file",uploadName("..",ByteArray(0)))
        assertEquals("file",uploadName(null,byteArrayOf(1,2,3)))
    }

    @Test fun tailscaleDeviceNamesAreOneLowercaseDnsLabel() {
        assertEquals("",TailscaleHostname.normalize("  "))
        assertEquals("test-phone",TailscaleHostname.normalize(" Test-Phone "))
        assertEquals("a",TailscaleHostname.normalize("a"))
        assertEquals("a".repeat(63),TailscaleHostname.normalize("a".repeat(63)))
        assertEquals(null,TailscaleHostname.normalize("a".repeat(64)))
        assertEquals(null,TailscaleHostname.normalize("-phone"))
        assertEquals(null,TailscaleHostname.normalize("phone-"))
        assertEquals(null,TailscaleHostname.normalize("my phone"))
        assertEquals(null,TailscaleHostname.normalize("phone.local"))
    }

    @Test fun paneSplitLinesParseOnlyUsableBorders() {
        fun json(text: String)=org.json.JSONObject(text)
        assertEquals(PaneSplitLine("s",true,.5f,0f,0f,1f,1f,"a","b"),
            PaneSplitLine.parse(json("""{"id":"s","direction":"horizontal","ratio":0.5,"rect":[0,0,1,1],"before":"a","after":"b"}""")))
        assertEquals(false,PaneSplitLine.parse(json("""{"id":"s","direction":"vertical","ratio":0.3,"rect":[0.5,0,0.5,1],"before":"a","after":"b"}"""))!!.horizontal)
        assertEquals(null,PaneSplitLine.parse(json("""{"direction":"diagonal","ratio":0.5,"rect":[0,0,1,1],"before":"a","after":"b"}""")))
        assertEquals(null,PaneSplitLine.parse(json("""{"direction":"horizontal","ratio":1.0,"rect":[0,0,1,1],"before":"a","after":"b"}""")))
        assertEquals(null,PaneSplitLine.parse(json("""{"direction":"horizontal","ratio":0.5,"rect":[0,0,1,1],"before":"a","after":"a"}""")))
        assertEquals(null,PaneSplitLine.parse(json("""{"direction":"horizontal","ratio":0.5,"rect":[0,0,0,1],"before":"a","after":"b"}""")))
    }
}
