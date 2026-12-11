package io.github.r1x1.concertina

internal enum class ToolbarEnterAction(val label: String, val icon: ChromeIcon) {
    ENTER("Enter", ChromeIcon.ENTER),
    NEWLINE("Insert newline", ChromeIcon.ENTER),
    SEND("Send prompt", ChromeIcon.SEND);

    companion object {
        fun resolve(enabled: Boolean, imeEnterSubmits: Boolean, program: ProgramIdentity?): ToolbarEnterAction {
            if (!enabled || program == null || program.pending) return ENTER
            val supported = when (program.kind) {
                ProgramKind.CLAUDE, ProgramKind.CODEX -> true
                ProgramKind.TERMINAL -> program.executable == "pi" || program.executable == "opencode"
                else -> false
            }
            if (!supported) return ENTER
            return if (imeEnterSubmits) NEWLINE else SEND
        }
    }
}

/** Stable preference IDs; terminal input behavior remains owned by KeyboardBar. */
internal enum class ToolbarKey(
    val id: String,
    val label: String,
    val icon: ChromeIcon? = null,
    val terminal: String = "",
    val controlLetter: String = "",
    val keyCap: String = label,
    val preferTextCap: Boolean = false,
) {
    ESCAPE("escape", "Escape", ChromeIcon.ESCAPE, "esc", keyCap = "Esc", preferTextCap = true),
    CONTROL("control", "Ctrl", ChromeIcon.CONTROL, keyCap = "Ctrl", preferTextCap = true),
    ALT("alt", "Alt", ChromeIcon.ALT, keyCap = "Alt", preferTextCap = true),
    SHIFT("shift", "Shift", ChromeIcon.SHIFT),
    TAB("tab", "Tab", ChromeIcon.TAB_KEY, "tab"),
    ARROWS("arrows", "Arrows / joystick", ChromeIcon.ARROWS),
    ENTER("enter", "Enter", ChromeIcon.ENTER, "enter"),
    PASTE("paste", "Paste", ChromeIcon.PASTE),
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
    F12("f12", "F12", terminal = "f12");

    val showsIcon: Boolean get() = icon != null && !preferTextCap
}

internal data class ToolbarRailPlan(val scrollable: Boolean, val gapDp: Float)

internal object ToolbarRailLayout {
    const val FIT_GAP_DP = 4f
    const val SCROLL_GAP_DP = 5f

    fun minKeyWidthDp(key: ToolbarKey, fontScale: Float = 1f): Float {
        if (key.showsIcon) return 33f // 19 dp icon with 7 dp on each side
        val scale = fontScale.coerceIn(1f, 1.5f)
        val base = when {
            key.keyCap.length >= 4 -> 40f
            key.keyCap.length == 3 -> 37f
            else -> 35f
        }
        return base * scale
    }

    fun scrollKeyWidthDp(key: ToolbarKey, fontScale: Float = 1f): Float =
        maxOf(42f, minKeyWidthDp(key, fontScale) + 6f)

    /** Fill all available rail width evenly when every key fits; scroll only on overflow. */
    fun plan(keys: List<ToolbarKey>, availableWidthDp: Float, fontScale: Float = 1f): ToolbarRailPlan {
        if (keys.isEmpty()) return ToolbarRailPlan(scrollable = false, gapDp = FIT_GAP_DP)
        val minTotal = keys.sumOf { minKeyWidthDp(it, fontScale).toDouble() }.toFloat() +
            FIT_GAP_DP * (keys.size - 1)
        return if (minTotal <= availableWidthDp) {
            ToolbarRailPlan(scrollable = false, gapDp = FIT_GAP_DP)
        } else {
            ToolbarRailPlan(scrollable = true, gapDp = SCROLL_GAP_DP)
        }
    }
}

internal object ToolbarLayout {
    const val MAX_KEYS=7
    val defaults=listOf(ToolbarKey.ESCAPE,ToolbarKey.CONTROL,ToolbarKey.ALT,ToolbarKey.SHIFT,ToolbarKey.TAB,ToolbarKey.ARROWS,ToolbarKey.ENTER)
    fun normalize(keys: List<ToolbarKey>)=keys.distinct().take(MAX_KEYS)
    fun encode(keys: List<ToolbarKey>)=normalize(keys).joinToString(",") {it.id}
    fun decode(raw: String?): List<ToolbarKey> {
        if(raw==null) return defaults
        if(raw.isEmpty()) return emptyList()
        val keys=raw.split(',').mapNotNull {id->ToolbarKey.entries.firstOrNull {it.id==id}}
        return normalize(keys).ifEmpty {defaults}
    }
    fun assign(keys: List<ToolbarKey>,index: Int,key: ToolbarKey): List<ToolbarKey> {
        if(index !in keys.indices) return if(keys.size<MAX_KEYS && key !in keys) keys+key else keys
        val result=keys.toMutableList();val previous=result.indexOf(key)
        if(previous>=0) result[previous]=result[index]
        result[index]=key
        return result
    }
    fun drop(keys: List<ToolbarKey>,key: ToolbarKey,index: Int): List<ToolbarKey> {
        val existing=keys.indexOf(key)
        val target=index.coerceIn(0,keys.lastIndex.coerceAtLeast(0))
        if(existing>=0) return keys.toMutableList().apply {removeAt(existing);add(target.coerceAtMost(size),key)}
        if(keys.size==MAX_KEYS) return assign(keys,target,key)
        return keys.toMutableList().apply {add(index.coerceIn(0,size),key)}
    }
    fun move(keys: List<ToolbarKey>,index: Int,step: Int): List<ToolbarKey> {
        val to=index+step
        if(index !in keys.indices || to !in keys.indices) return keys
        return keys.toMutableList().apply {add(to,removeAt(index))}
    }
}
