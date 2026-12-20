package app.gamenative.ex.hubcap

/** A deliberately small data grammar. No Lua engine, evaluation, globals, or expressions. */
internal object HubcapLuaParser {
    private val declaration = Regex("(addappid|setManifestid)\\s*\\(([^()]*)\\)\\s*;?", RegexOption.IGNORE_CASE)
    private val number = Regex("[0-9]+")
    private val keyPattern = Regex("[0-9a-fA-F]{64}")
    private val buildPattern = Regex("(?im)^\\s*--\\s*build\\s*id\\s*[:=]\\s*([0-9]+)")

    fun parse(source: String, appId: Int): HubcapParsedLua {
        if (source.length > 2 * 1024 * 1024 || appId <= 0) invalid("Invalid Lua metadata size or app ID")
        val clean = removeComments(source.removePrefix("\uFEFF"))
        val appIds = mutableSetOf<Int>()
        val keys = linkedMapOf<Int, String>()
        val pins = linkedMapOf<Int, String>()
        var offset = 0
        while (offset < clean.length) {
            if (clean[offset].isWhitespace()) { offset++; continue }
            val match = declaration.find(clean, offset)?.takeIf { it.range.first == offset }
                ?: invalid("Unsupported or malformed Lua declaration")
            val args = match.groupValues[2].split(',').map { it.trim() }
            val id = args.firstOrNull()?.takeIf { number.matches(it) }?.toIntOrNull()?.takeIf { it > 0 }
                ?: invalid("Invalid app or depot ID")
            when (match.groupValues[1].lowercase()) {
                "addappid" -> {
                    if (args.size !in 1..3) invalid("Malformed addappid declaration")
                    if (args.size >= 2 && args[1] !in listOf("0", "1")) invalid("Unsupported addappid flags")
                    appIds += id
                    if (args.size == 3) {
                        val key = unquote(args[2]).lowercase()
                        if (!keyPattern.matches(key)) invalid("Depot key must contain 64 hexadecimal characters")
                        val existing = keys.put(id, key)
                        if (existing != null && existing != key) invalid("Conflicting depot keys")
                    }
                }
                "setmanifestid" -> {
                    if (args.size !in 2..3) invalid("Unsupported manifest declaration")
                    // Hubcap may supply an install-size hint in bytes. Download sizes come
                    // from the validated binary manifest, so only validate this optional hint.
                    if (args.size == 3 && (!number.matches(args[2]) || args[2].toULongOrNull() == null)) {
                        invalid("Invalid manifest size")
                    }
                    val pin = unquote(args[1])
                    if (!number.matches(pin) || pin.toULongOrNull()?.let { it > 0uL } != true) invalid("Invalid unsigned manifest ID")
                    val normalized = pin.toULong().toString()
                    val existing = pins.put(id, normalized)
                    if (existing != null && existing != normalized) invalid("Conflicting depot manifest IDs")
                }
            }
            offset = match.range.last + 1
        }
        if (appId !in appIds) invalid("Bundle does not declare the requested app")
        if (pins.isEmpty() || keys.isEmpty()) invalid("Bundle has no downloadable depots")
        // Some bundles attach a key to the root app declaration as well. It is not
        // a downloadable depot unless a manifest is explicitly pinned for it.
        if (pins.keys.any { it !in keys } || (keys.keys - pins.keys).any { it != appId }) {
            invalid("Each depot needs both a key and a manifest ID")
        }
        return HubcapParsedLua(pins.map { (id, pin) -> HubcapDepot(id, pin, keys.getValue(id), "") }, buildPattern.find(source)?.groupValues?.get(1))
    }

    private fun unquote(value: String): String {
        if (value.length >= 2 && value.first() in "\"'" && value.last() == value.first()) return value.substring(1, value.lastIndex)
        return value
    }

    private fun removeComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var quote: Char? = null
        while (i < source.length) {
            val c = source[i]
            if (quote != null) {
                if (c == '\\' || c == '\n' || c == '\r') invalid("Escapes and multiline strings are not supported")
                out.append(c)
                if (c == quote) quote = null
                i++
            } else if (source.startsWith("--[[", i)) {
                val end = source.indexOf("]]", i + 4)
                if (end < 0) invalid("Unterminated Lua comment")
                out.append(' ')
                i = end + 2
            } else if (source.startsWith("--", i)) {
                i = source.indexOf('\n', i).takeIf { it >= 0 } ?: source.length
                out.append('\n')
            } else {
                if (c in "\"'") quote = c
                out.append(c)
                i++
            }
        }
        if (quote != null) invalid("Unterminated Lua string")
        return out.toString()
    }

    private fun invalid(message: String): Nothing = throw HubcapException(message)
}
