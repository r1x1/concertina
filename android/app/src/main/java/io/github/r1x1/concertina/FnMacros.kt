package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

internal data class FnMacro(val id: String, val label: String, val sequence: String)

internal object FnMacroConfig {
    val defaults = listOf(
        FnMacro("claude", "Claude", "claude<Enter>"),
        FnMacro("codex", "Codex", "codex<Enter>"),
        FnMacro("opencode", "Opencode", "opencode<Enter>"),
        FnMacro("pi", "Pi", "pi<Enter>"),
        FnMacro("agy", "Agy", "agy<Enter>"),
    )
    private val keyToken = Regex("(<?)<([A-Za-z][A-Za-z0-9 ]*)>")

    fun validLabel(label: String) = label.isNotBlank() && label.none { it.isISOControl() }

    fun terminalInput(sequence: String): String? {
        if (sequence.isEmpty() || sequence.any { it.isISOControl() }) return null
        return keyToken.replace(sequence) { token ->
            val name = token.groupValues[2].trim().lowercase(Locale.ROOT).removeSuffix(" key").replace(" ", "")
            val key = TerminalInput.key(when (name) {
                "escape" -> "esc"
                "return" -> "enter"
                else -> name
            })
            when {
                key.isEmpty() -> token.value
                token.groupValues[1].isNotEmpty() -> token.value.drop(1)
                key == TerminalInput.key("esc") -> TerminalInput.ESCAPE
                else -> key
            }
        }
    }

    fun encode(macros: List<FnMacro>): String = JSONArray().apply {
        macros.forEach { macro ->
            put(JSONObject().put("id", macro.id).put("label", macro.label)
                .put("sequence", macro.sequence))
        }
    }.toString()

    fun restore(saved: String?): List<FnMacro> {
        if (saved == null) return defaults
        val entries = try {
            JSONArray(saved)
        } catch (_: JSONException) {
            return defaults
        }
        return entries.objects { entry ->
            val item = entry as? JSONObject ?: return@objects null
            val id = item.optString("id")
            val label = item.optString("label")
            val sequence = item.optString("sequence")
            if (id.isBlank() || !validLabel(label) || terminalInput(sequence) == null) return@objects null
            FnMacro(id, label, sequence)
        }.filterNotNull().distinctBy { it.id }
    }
}
