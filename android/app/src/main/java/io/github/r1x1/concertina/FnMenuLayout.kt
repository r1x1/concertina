package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class FnMenuSection(val id: String, val title: String, val buttons: List<String> = emptyList())

internal object FnMenuLayout {
    val defaults = listOf(
        FnMenuSection("navigation", "Navigation", listOf(
            ToolbarKey.HOME, ToolbarKey.END, ToolbarKey.DELETE, ToolbarKey.PAGE_UP, ToolbarKey.PAGE_DOWN, ToolbarKey.INSERT,
        ).map { it.id }),
        FnMenuSection("function", "Function keys", ToolbarKey.entries.filter { it in ToolbarKey.F1..ToolbarKey.F12 }.map { it.id }),
    )

    // Keep empty sections in the editor, but never show missing catalog entries or duplicate buttons.
    fun normalize(sections: List<FnMenuSection>, available: Set<String>): List<FnMenuSection> {
        val seen = mutableSetOf<String>()
        return sections.filter { it.id.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.id }.map { section ->
            section.copy(buttons = section.buttons.filter { it in available && seen.add(it) })
        }
    }

    fun encode(sections: List<FnMenuSection>): String = JSONArray().apply {
        sections.forEach { section ->
            put(JSONObject().put("id", section.id).put("title", section.title).put("buttons", JSONArray(section.buttons)))
        }
    }.toString()

    fun decode(raw: String, available: Set<String>): List<FnMenuSection> {
        val saved = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            return defaults
        }
        val sections = saved.objects { entry ->
            val section = entry as? JSONObject ?: return@objects null
            FnMenuSection(section.optString("id"), section.optString("title"),
                section.optJSONArray("buttons").objects { it as? String }.filterNotNull())
        }.filterNotNull()
        return normalize(sections, available)
    }

    // Import the old flyout once. Subsequent toolbar changes must never add or hide Fn buttons.
    fun migrate(hidden: Set<String>, rows: List<ToolbarRow>, rawMacros: String?, available: Set<String>): List<FnMenuSection> {
        val sections = defaults.map { it.copy(buttons = it.buttons - hidden) }.toMutableList()
        if (rows.none { ToolbarKey.ENTER.id in it.buttons }) {
            sections += FnMenuSection("input", "Input", listOf(ToolbarKey.ENTER.id))
        }
        val legacy = try {
            rawMacros?.let { JSONArray(it) }
        } catch (_: JSONException) {
            null
        }
        val macros = legacy.objects { entry ->
            val item = entry as? JSONObject ?: return@objects null
            if (item.optBoolean("enabled")) "macro:${item.optString("id")}" else null
        }.filterNotNull().filter { it in available }
        if (macros.isNotEmpty()) sections += FnMenuSection("macros", "Macros", macros)
        return normalize(sections, available)
    }

    fun place(sections: List<FnMenuSection>, button: String, destination: String?): List<FnMenuSection> =
        sections.map { section ->
            val remaining = section.buttons - button
            section.copy(buttons = if (section.id == destination) remaining + button else remaining)
        }
}
