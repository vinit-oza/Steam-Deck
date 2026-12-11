package com.deskdeck.app.model

/**
 * Validates key combinations on the phone so mistakes show up while editing.
 * The Windows companion parses again and is the final authority.
 * Grammar: zero or more of Ctrl/Alt/Shift/Win plus exactly one main key, joined by '+'.
 */
object Hotkeys {
    val modifierOrder = listOf("Ctrl", "Alt", "Shift", "Win")

    private val keys: Map<String, String> = buildMap {
        fun add(name: String, vararg aliases: String) {
            put(name.lowercase(), name)
            aliases.forEach { put(it.lowercase(), name) }
        }
        ('A'..'Z').forEach { add(it.toString()) }
        ('0'..'9').forEach { add(it.toString()) }
        (1..24).forEach { add("F$it") }
        (0..9).forEach { add("Num$it", "Numpad$it") }
        add("Enter", "Return"); add("Esc", "Escape"); add("Tab"); add("Space", "Spacebar")
        add("Backspace"); add("Delete", "Del"); add("Insert", "Ins"); add("Home"); add("End")
        add("PageUp", "PgUp"); add("PageDown", "PgDn")
        add("Left", "ArrowLeft"); add("Up", "ArrowUp"); add("Right", "ArrowRight"); add("Down", "ArrowDown")
        add("PrintScreen", "PrtSc", "PrintScr"); add("Pause")
        add(";", "Semicolon"); add("=", "Equals", "Plus"); add(",", "Comma"); add("-", "Minus")
        add(".", "Period", "Dot"); add("/", "Slash"); add("`", "Backquote", "Grave")
        add("[", "LeftBracket"); add("\\", "Backslash"); add("]", "RightBracket"); add("'", "Quote")
    }

    sealed interface Result {
        data class Ok(val canonical: String, val modifiers: Set<String>, val key: String) : Result
        data class Invalid(val message: String) : Result
    }

    fun parse(input: String?): Result {
        if (input.isNullOrBlank()) return Result.Invalid("Shortcut is empty")
        val raw = input.trim()
        if (raw.length > 64) return Result.Invalid("Shortcut is too long")
        val tokens = raw.split('+').map { it.trim() }.toMutableList()
        if (tokens.size >= 2 && tokens[tokens.size - 1].isEmpty() && tokens[tokens.size - 2].isEmpty()) {
            tokens.removeAt(tokens.size - 1); tokens[tokens.size - 1] = "Plus"
        }
        if (tokens.any { it.isEmpty() }) return Result.Invalid("Shortcut has an empty part")
        val mods = LinkedHashSet<String>()
        var key: String? = null
        for (t in tokens) {
            val m = when (t.lowercase()) {
                "ctrl", "control" -> "Ctrl"
                "alt" -> "Alt"
                "shift" -> "Shift"
                "win", "windows", "meta", "super" -> "Win"
                else -> null
            }
            if (m != null) {
                if (!mods.add(m)) return Result.Invalid("$t appears twice")
            } else if (key != null) {
                return Result.Invalid("Only one main key is allowed")
            } else {
                key = keys[t.lowercase()] ?: return Result.Invalid("Unknown key \"$t\"")
            }
        }
        if (key == null) return Result.Invalid("Add a main key, such as M or F5")
        if ("Ctrl" in mods && "Alt" in mods && key == "Delete") return Result.Invalid("Ctrl+Alt+Delete is reserved by Windows")
        if ("Win" in mods && key == "L") return Result.Invalid("Win+L (lock) is reserved by Windows")
        return Result.Ok(build(mods, key), mods, key)
    }

    fun build(mods: Set<String>, key: String): String =
        (modifierOrder.filter { it in mods } + key).joinToString("+")

    fun keyName(input: String): String? = keys[input.trim().lowercase()]
}
