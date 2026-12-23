package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ControlShortcutConfigTest {
    @Test fun prefixControlAndFollowingPlainKeysHaveDistinctBytes() {
        assertEquals("\u000c",ControlShortcutConfig.decode("L"))
        assertEquals("\u0000l",ControlShortcutConfig.decode("Space + L"))
        assertEquals("\u0000\u000c",ControlShortcutConfig.decode("Space + Ctrl + L"))
        assertEquals("\u0000l\r",ControlShortcutConfig.decode("Ctrl+Space+L+Enter"))
        assertEquals("\u0000L",ControlShortcutConfig.decode("Space + Shift + L"))
        assertEquals("\u001bl",ControlShortcutConfig.decode("[ + L"))
    }
    @Test fun recorderSavesCtrlSlashAndKeepsPlainSlashInLaterSteps() {
        val key = RecordedControlKey(ControlKeyRecorder.token('/'))
        val item = ControlKeyRecorder.item("", listOf(key))
        assertEquals(ControlShortcut("^/", "/"), item)
        assertEquals(listOf(key), ControlKeyRecorder.decode(item.keys))
        assertEquals("\u001f", ControlShortcutConfig.decode(item.keys))
        assertEquals("\u001f", ControlShortcutConfig.decode("Ctrl + /"))
        assertEquals("\u0000/\u001f", ControlShortcutConfig.decode("Space + / + Ctrl + /"))
    }
    @Test fun labelsAndSequencesRoundTripAndDefaultsStayCompatible() {
        val items=ControlShortcutConfig.parse("L\nWorkspace = Space + L\nSpace + Ctrl + L")
        assertEquals(listOf("^L","Workspace","^Space ^L"),items.map {it.label})
        assertEquals(items,ControlShortcutConfig.parse(ControlShortcutConfig.editorText(items)))
        assertEquals(items,ControlShortcutConfig.restore(ControlShortcutConfig.editorText(items)))
        assertEquals(ControlShortcutConfig.defaults,ControlShortcutConfig.restore(null))
        assertEquals(ControlShortcutConfig.defaults,ControlShortcutConfig.restore("Ctrl +"))
        assertEquals(listOf(26,4,3,18,12,23,1,5,10,29,31),ControlShortcutConfig.defaults.map {ControlShortcutConfig.decode(it.keys).single().code})
        assertEquals("Control Z",ControlShortcutConfig.defaults.first().description)
        assertEquals("Control /",ControlShortcutConfig.defaults.last().description)
    }
    @Test fun invalidSequencesAndDuplicateLabelsAreRejected() {
        for(text in listOf("","Ctrl","Space +", "Space ++ L","NotAKey","C\nC","Name = C\nName = D","Name = \u001b","😀")) {
            assertThrows("Must reject $text",IllegalArgumentException::class.java) {ControlShortcutConfig.parse(text)}
        }
    }
    @Test fun namedNavigationKeysAndPlainPlusAreSupported() {
        assertEquals("\u0000\u001b[D",ControlShortcutConfig.decode("Space + Left"))
        assertEquals("\u0000+",ControlShortcutConfig.decode("Space + Plus"))
        assertEquals("\u0000\u001b[1;5D",ControlShortcutConfig.decode("Space + Ctrl + Left"))
    }
    @Test fun recordedKeysRoundTripAndOptionalNamesValidate() {
        val keys=listOf(RecordedControlKey("Space"),RecordedControlKey("l"),RecordedControlKey("Enter",control=true))
        val sequence=ControlKeyRecorder.encode(keys)
        assertEquals(keys,ControlKeyRecorder.decode(sequence))
        assertEquals("Ctrl+Space",keys[0].chip(0));assertEquals("L",keys[1].chip(1))
        val item=ControlKeyRecorder.item("Workspace",keys)
        assertEquals("Workspace",item.label);assertEquals("\u0000l\u001b[13;5u",ControlShortcutConfig.decode(item.keys))
        assertThrows(IllegalArgumentException::class.java) {ControlKeyRecorder.item("Empty",emptyList())}
        assertEquals("Plus",ControlKeyRecorder.token('+'))
    }

}
