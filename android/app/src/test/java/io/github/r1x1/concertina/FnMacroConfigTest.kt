package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class FnMacroConfigTest {
    @Test fun presetsStartDisabledAndSendTheirCommandFollowedByEnter() {
        val defaults = FnMacroConfig.restore(null)
        assertEquals(listOf("Claude", "Codex", "Opencode", "Pi"), defaults.map { it.label })
        assertTrue(defaults.none { it.enabled })
        assertEquals(listOf("claude\r", "codex\r", "opencode\r", "pi\r"),
            defaults.map { FnMacroConfig.terminalInput(it.sequence) })
    }

    @Test fun sequencesKeepLiteralTextAndExpandNamedKeysInOrder() {
        assertEquals("α\tβ\r\u001b[A\u001bOP", FnMacroConfig.terminalInput("α<Tab>β<enter key><Up><F1>"))
        assertEquals("  echo '<Enter>' <<EOF <file>  ",
            FnMacroConfig.terminalInput("  echo '<<Enter>' <<EOF <file>  "))
        assertNull(FnMacroConfig.terminalInput(""))
        assertNull(FnMacroConfig.terminalInput("a\nb"))
    }

    @Test fun savingKeepsEditsOrderAndAnIntentionallyEmptyList() {
        val presets = FnMacroConfig.defaults
        val edited = listOf(FnMacro("custom", "Check status", "git status<Enter>", true),
            presets.first().copy(label = "Claude Code", sequence = "claude --continue<Enter>", enabled = true))
        assertEquals(edited, FnMacroConfig.restore(FnMacroConfig.encode(edited)))
        assertEquals(emptyList<FnMacro>(), FnMacroConfig.restore(FnMacroConfig.encode(emptyList())))
        assertEquals(presets, FnMacroConfig.restore("corrupt"))
    }
}
