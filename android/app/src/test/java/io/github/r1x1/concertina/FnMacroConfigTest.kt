package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class FnMacroConfigTest {
    @Test fun presetsSendTheirCommandFollowedByEnter() {
        val defaults = FnMacroConfig.restore(null)
        assertEquals(listOf("Claude", "Codex", "Opencode", "Pi", "Agy"), defaults.map { it.label })
        assertEquals(listOf("claude\r", "codex\r", "opencode\r", "pi\r", "agy\r"),
            defaults.map { FnMacroConfig.terminalInput(it.sequence) })
    }

    @Test fun sequencesKeepLiteralTextAndExpandNamedKeysInOrder() {
        assertEquals("α\tβ\r\u001b[A\u001bOP", FnMacroConfig.terminalInput("α<Tab>β<enter key><Up><F1>"))
        assertEquals("  echo '<Enter>' <<EOF <file>  ",
            FnMacroConfig.terminalInput("  echo '<<Enter>' <<EOF <file>  "))
        assertEquals("\u001b[27u\u001b[27u", FnMacroConfig.terminalInput("<Esc><Escape>"))
        assertEquals("\u001b[27u:w\r", FnMacroConfig.terminalInput("<Esc>:w<Enter>"))
        assertEquals("<Esc>", FnMacroConfig.terminalInput("<<Esc>"))
        assertNull(FnMacroConfig.terminalInput(""))
        assertNull(FnMacroConfig.terminalInput("a\nb"))
    }

    @Test fun savingKeepsEditsOrderAndAnIntentionallyEmptyList() {
        val presets = FnMacroConfig.defaults
        val edited = listOf(FnMacro("custom", "Check status", "git status<Enter>"),
            presets.first().copy(label = "Claude Code", sequence = "claude --continue<Enter>"))
        assertFalse(FnMacroConfig.encode(edited).contains("enabled"))
        assertEquals(edited, FnMacroConfig.restore(FnMacroConfig.encode(edited)))
        assertEquals(emptyList<FnMacro>(), FnMacroConfig.restore(FnMacroConfig.encode(emptyList())))
        assertEquals(presets, FnMacroConfig.restore("corrupt"))
    }
}
