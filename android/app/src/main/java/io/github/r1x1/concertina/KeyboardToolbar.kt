package io.github.r1x1.concertina

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal enum class ToolbarEnterAction(val label: String, val icon: ChromeIcon, val input: String) {
    ENTER("Enter", ChromeIcon.ENTER, TerminalInput.key("enter")),
    NEWLINE("Insert newline", ChromeIcon.WRAP, "\n"),
    SEND("Send prompt", ChromeIcon.SEND, TerminalInput.key("enter"));

    companion object {
        fun resolve(
            enabled: Boolean,
            imeEnterSubmits: Boolean,
            program: ProgramIdentity?,
            rows: List<ToolbarRow> = emptyList(),
            fnMenu: List<FnMenuSection> = emptyList(),
        ): ToolbarEnterAction {
            if (!enabled || program == null || program.pending) return ENTER
            if (!program.takesPrompts) return ENTER
            // A dedicated Newline key leaves Enter available even when the IME submits.
            if (rows.any { ToolbarKey.NEWLINE.id in it.buttons } ||
                fnMenu.any { ToolbarKey.NEWLINE.id in it.buttons }) return ENTER
            return if (imeEnterSubmits) NEWLINE else SEND
        }
    }
}

internal sealed interface ToolbarButton {
    val id: String
    val label: String
    val icon: ChromeIcon? get() = null
    val keyCap: String get() = label
    val showsIcon: Boolean get() = false

    data class Shortcut(val shortcut: ControlShortcut) : ToolbarButton {
        override val id get() = "shortcut:${shortcut.label}"
        override val label get() = shortcut.label
    }

    data class Macro(val macro: FnMacro) : ToolbarButton {
        override val id get() = "macro:${macro.id}"
        override val label get() = macro.label
    }
}

internal enum class ToolbarPalette(val label: String) {
    KEYS("Keys"),
    SYMBOLS("Symbols"),
    FUNCTIONS("Functions"),
    SHORTCUTS("Ctrl shortcuts"),
    MACROS("Macros");

    fun includes(button: ToolbarButton): Boolean = when (button) {
        is ToolbarKey -> when {
            button.symbol != null -> this == SYMBOLS
            button.isFunction -> this == FUNCTIONS
            button.controlLetter.isNotEmpty() -> this == SHORTCUTS
            else -> this == KEYS
        }
        is ToolbarButton.Shortcut -> this == SHORTCUTS
        is ToolbarButton.Macro -> this == MACROS
    }
}

/** Stable preference IDs; terminal input behavior remains owned by KeyboardBar. */
internal enum class ToolbarKey(
    override val id: String,
    override val label: String,
    override val icon: ChromeIcon? = null,
    val terminal: String = "",
    val controlLetter: String = "",
    val symbol: String? = null,
    override val keyCap: String = symbol ?: label,
    val preferTextCap: Boolean = false,
    val isFunction: Boolean = false,
) : ToolbarButton {
    ESCAPE("escape", "Escape", ChromeIcon.ESCAPE, "esc", keyCap = "Esc", preferTextCap = true),
    CONTROL("control", "Ctrl", ChromeIcon.CONTROL, keyCap = "Ctrl", preferTextCap = true),
    ALT("alt", "Alt", ChromeIcon.ALT, keyCap = "Alt", preferTextCap = true),
    SHIFT("shift", "Shift", ChromeIcon.SHIFT),
    TAB("tab", "Tab", ChromeIcon.TAB_KEY, "tab"),
    ARROWS("arrows", "Arrows", ChromeIcon.ARROWS),
    ENTER("enter", "Enter", ChromeIcon.ENTER, "enter"),
    NEWLINE("newline", "Newline", ChromeIcon.WRAP),
    WRITE("write", "Prompt editor", ChromeIcon.EDIT, isFunction = true),
    FN("fn", "Fn menu", keyCap = "Fn", isFunction = true),
    KEYBOARD("keyboard", "Keyboard", ChromeIcon.KEYBOARD, isFunction = true),
    PASTE("paste", "Paste", ChromeIcon.PASTE, isFunction = true),
    ATTACH_FILE("attach-file", "Attach file", ChromeIcon.FILE, isFunction = true),
    ATTACH_IMAGE("attach-image", "Attach image", ChromeIcon.IMAGE, isFunction = true),
    COPY_VIEWPORT("copy-viewport", "Copy viewport", ChromeIcon.COPY, isFunction = true),
    BACKSPACE("backspace", "Backspace", ChromeIcon.BACKSPACE, "backspace"),
    DELETE("delete", "Delete", null, "delete", keyCap = "Del"),
    HOME("home", "Home", null, "home", keyCap = "Home"),
    END("end", "End", null, "end", keyCap = "End"),
    PAGE_UP("pageup", "Page Up", null, "pageup", keyCap = "PgUp"),
    PAGE_DOWN("pagedown", "Page Down", null, "pagedown", keyCap = "PgDn"),
    INSERT("insert", "Insert", null, "insert", keyCap = "Ins"),
    UP("up", "Up", ChromeIcon.UP, "up"),
    DOWN("down", "Down", ChromeIcon.DOWN, "down"),
    LEFT("left", "Left", ChromeIcon.LEFT, "left"),
    RIGHT("right", "Right", ChromeIcon.RIGHT, "right"),
    CTRL_C("ctrl-c", "Ctrl+C", controlLetter = "c", keyCap = "^C"),
    CTRL_D("ctrl-d", "Ctrl+D", controlLetter = "d", keyCap = "^D"),
    CTRL_Z("ctrl-z", "Ctrl+Z", controlLetter = "z", keyCap = "^Z"),
    CTRL_L("ctrl-l", "Ctrl+L", controlLetter = "l", keyCap = "^L"),
    CTRL_R("ctrl-r", "Ctrl+R", controlLetter = "r", keyCap = "^R"),
    F1("f1", "F1", terminal = "f1"),
    F2("f2", "F2", terminal = "f2"),
    F3("f3", "F3", terminal = "f3"),
    F4("f4", "F4", terminal = "f4"),
    F5("f5", "F5", terminal = "f5"),
    F6("f6", "F6", terminal = "f6"),
    F7("f7", "F7", terminal = "f7"),
    F8("f8", "F8", terminal = "f8"),
    F9("f9", "F9", terminal = "f9"),
    F10("f10", "F10", terminal = "f10"),
    F11("f11", "F11", terminal = "f11"),
    F12("f12", "F12", terminal = "f12"),

    FORWARD_SLASH("forward-slash", "Forward slash", symbol = "/"),
    HYPHEN("hyphen", "Hyphen", symbol = "-"),
    UNDERSCORE("underscore", "Underscore", symbol = "_"),
    TILDE("tilde", "Tilde", symbol = "~"),
    PIPE("pipe", "Pipe", symbol = "|"),
    BACKSLASH("backslash", "Backslash", symbol = "\\"),
    COLON("colon", "Colon", symbol = ":"),
    DOLLAR("dollar", "Dollar sign", symbol = "$"),
    GREATER_THAN("greater-than", "Greater than", symbol = ">"),
    AMPERSAND("ampersand", "Ampersand", symbol = "&"),
    ASTERISK("asterisk", "Asterisk", symbol = "*"),
    BACKTICK("backtick", "Backtick", symbol = "`"),
    SINGLE_QUOTE("single-quote", "Single quote", symbol = "'"),
    DOUBLE_QUOTE("double-quote", "Double quote", symbol = "\""),
    SEMICOLON("semicolon", "Semicolon", symbol = ";"),
    LESS_THAN("less-than", "Less than", symbol = "<"),
    EQUALS("equals", "Equals", symbol = "="),
    PLUS("plus", "Plus", symbol = "+"),
    LEFT_PAREN("left-paren", "Left parenthesis", symbol = "("),
    RIGHT_PAREN("right-paren", "Right parenthesis", symbol = ")"),
    LEFT_BRACKET("left-bracket", "Left bracket", symbol = "["),
    RIGHT_BRACKET("right-bracket", "Right bracket", symbol = "]"),
    LEFT_BRACE("left-brace", "Left brace", symbol = "{"),
    RIGHT_BRACE("right-brace", "Right brace", symbol = "}"),
    AT("at", "At sign", symbol = "@"),
    HASH("hash", "Hash", symbol = "#"),
    PERCENT("percent", "Percent", symbol = "%"),
    CARET("caret", "Caret", symbol = "^"),
    EXCLAMATION("exclamation", "Exclamation mark", symbol = "!"),
    QUESTION("question", "Question mark", symbol = "?");

    override val showsIcon: Boolean get() = icon != null && !preferTextCap
}

/** [pinned] counts the trailing buttons that stay in place while the rest of an overfull row scrolls. */
internal data class ToolbarRailPlan(val scrollable: Boolean, val gapDp: Float, val pinned: Int = 0)

internal object ToolbarRailLayout {
    const val FIT_GAP_DP = 4f
    const val SCROLL_GAP_DP = 5f

    fun minKeyWidthDp(key: ToolbarButton, fontScale: Float = 1f): Float {
        if (key.showsIcon) return 32f // 19 dp icon with at least 6 dp on each side
        val scale = fontScale.coerceIn(1f, 1.5f)
        val base = when {
            key !is ToolbarKey -> (key.keyCap.length.coerceAtMost(12) * 7f + 14f).coerceAtLeast(35f)
            else -> (key.keyCap.length * 7f + 5f).coerceAtLeast(32f)
        }
        return base * scale
    }

    fun scrollKeyWidthDp(key: ToolbarButton, fontScale: Float = 1f): Float =
        maxOf(42f, minKeyWidthDp(key, fontScale) + 6f)

    /** Fill all available rail width evenly when every key fits; scroll only on overflow. */
    fun plan(keys: List<ToolbarButton>, availableWidthDp: Float, fontScale: Float = 1f): ToolbarRailPlan {
        if (keys.isEmpty()) return ToolbarRailPlan(scrollable = false, gapDp = FIT_GAP_DP)
        val fitWidth = keys.sumOf { minKeyWidthDp(it, fontScale).toDouble() }.toFloat() +
            FIT_GAP_DP * (keys.size - 1)
        // Keys share the width equally, so the widest key cap has to fit in one share.
        val share = (availableWidthDp - FIT_GAP_DP * (keys.size - 1)) / keys.size
        val widestCap = keys.maxOf { if (it is ToolbarKey) minKeyWidthDp(it, fontScale) else 0f }
        return if (fitWidth <= availableWidthDp && widestCap <= share) {
            ToolbarRailPlan(scrollable = false, gapDp = FIT_GAP_DP)
        } else {
            val pinned = keys.takeLastWhile { it in ToolbarLayout.actions }.size
            ToolbarRailPlan(scrollable = true, gapDp = SCROLL_GAP_DP, pinned = if (pinned == keys.size) 0 else pinned)
        }
    }
}

internal data class ToolbarRow(val id: String, val buttons: List<String> = emptyList())

internal object ToolbarLayout {
    const val MAX_KEYS=10
    val actions = listOf(ToolbarKey.WRITE, ToolbarKey.FN, ToolbarKey.KEYBOARD)
    // Nine keys are the most that fit a 360 dp phone without scrolling.
    val defaults=listOf(ToolbarKey.ESCAPE,ToolbarKey.CONTROL,ToolbarKey.SHIFT,ToolbarKey.TAB,ToolbarKey.ARROWS,ToolbarKey.ENTER)+actions
    private val keysById = ToolbarKey.entries.associateBy { it.id }
    val defaultRows = listOf(ToolbarRow("default", defaults.map { it.id }))
    /** What an install that never edited its toolbar showed beside the fixed buttons. */
    val oldDefaultRows = listOf(ToolbarRow("default", listOf("escape", "control", "alt", "shift", "tab", "arrows", "enter")))

    fun catalog(shortcuts: List<ControlShortcut>, macros: List<FnMacro>): Map<String, ToolbarButton> =
        (ToolbarKey.entries + shortcuts.map { ToolbarButton.Shortcut(it) } + macros.map { ToolbarButton.Macro(it) })
            .associateBy { it.id }

    fun normalize(rows: List<ToolbarRow>): List<ToolbarRow> = rows.distinctBy { it.id }
        .map { it.copy(buttons = it.buttons.distinct().take(MAX_KEYS)) }
        .ifEmpty { listOf(ToolbarRow("default")) }

    fun encode(rows: List<ToolbarRow>): String = JSONArray().apply {
        normalize(rows).forEach { row ->
            put(JSONObject().put("id", row.id).put("buttons", JSONArray(row.buttons)))
        }
    }.toString()

    fun decode(raw: String?): List<ToolbarRow> {
        if (raw == null) return defaultRows
        if (!raw.startsWith("[")) {
            val buttons = raw.split(',').filter { it in keysById }
            return if (buttons.isEmpty() && raw.isNotEmpty()) defaultRows
            else normalize(listOf(ToolbarRow("default", buttons)))
        }
        val saved = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            return defaultRows
        }
        return normalize(saved.objects { entry ->
            val row = entry as? JSONObject ?: return@objects null
            val id = row.optString("id").takeIf { it.isNotBlank() } ?: return@objects null
            ToolbarRow(id, row.optJSONArray("buttons").objects { it as? String }.filterNotNull())
        }.filterNotNull())
    }

    /** Older layouts drew these buttons outside the saved rows. Add them once, so they stay until you remove them. */
    fun addActions(rows: List<ToolbarRow>, fnMenu: Set<String> = emptySet()): List<ToolbarRow> {
        val placed = rows.flatMapTo(mutableSetOf()) { it.buttons }
        if (ToolbarKey.WRITE.id in fnMenu) placed += ToolbarKey.WRITE.id
        val missing = actions.map { it.id }.filter { it !in placed }
        val last = rows.indexOfLast { it.buttons.isNotEmpty() }.takeIf { it >= 0 } ?: rows.lastIndex
        return normalize(rows.mapIndexed { index, row ->
            if (index == last) row.copy(buttons = row.buttons.take(MAX_KEYS - missing.size) + missing) else row
        })
    }

    fun <T> assign(keys: List<T>,index: Int,key: T): List<T> {
        if(index !in keys.indices) return if(keys.size<MAX_KEYS && key !in keys) keys+key else keys
        val result=keys.toMutableList();val previous=result.indexOf(key)
        if(previous>=0) result[previous]=result[index]
        result[index]=key
        return result
    }
    fun <T> drop(keys: List<T>,key: T,index: Int): List<T> {
        val existing=keys.indexOf(key)
        val target=index.coerceIn(0,keys.lastIndex.coerceAtLeast(0))
        if(existing>=0) return keys.toMutableList().apply {removeAt(existing);add(target.coerceAtMost(size),key)}
        if(keys.size==MAX_KEYS) return assign(keys,target,key)
        return keys.toMutableList().apply {add(index.coerceIn(0,size),key)}
    }
    fun <T> move(keys: List<T>,index: Int,step: Int): List<T> {
        val to=index+step
        if(index !in keys.indices || to !in keys.indices) return keys
        return keys.toMutableList().apply {add(to,removeAt(index))}
    }
}
