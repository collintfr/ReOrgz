package com.collintfr.orgzly

/** The words that mark a task as open or done, in order. */
data class Keywords(val todo: List<String> = listOf("TODO"), val done: List<String> = listOf("DONE")) {
    val all: List<String> get() = todo + done
    fun isDone(state: String?): Boolean = state != null && state in done
    fun isTodo(state: String?): Boolean = state != null && state in todo

    companion object {
        private val SETTING = Regex("""^#\+(?:SEQ_|TYP_)?TODO:(.*)$""", RegexOption.IGNORE_CASE)

        /** Reads "#+TODO:" lines. Returns [default] if the text has none. */
        fun fromPreamble(preamble: String, default: Keywords): Keywords {
            val todo = mutableListOf<String>()
            val done = mutableListOf<String>()
            preamble.lineSequence().forEach { line ->
                val words = SETTING.find(line.trim())?.groupValues?.get(1)?.split(' ', '\t')
                    ?.filter { it.isNotBlank() } ?: return@forEach
                val bar = words.indexOf("|")
                val names = words.map { it.substringBefore('(') }
                if (bar >= 0) {
                    todo += names.take(bar)
                    done += names.drop(bar + 1)
                } else if (names.isNotEmpty()) {
                    todo += names.dropLast(1)
                    done += names.last()
                }
            }
            return if (todo.isEmpty() && done.isEmpty()) default else Keywords(todo.distinct(), done.distinct())
        }
    }
}

data class Property(val name: String, val value: String)

/**
 * One heading and the text under it, without its child headings. It keeps the exact source text
 * in four parts, and [raw] joins them back together.
 */
class Entry private constructor(
    val headline: String,
    val planning: String,
    val drawer: String,
    val body: String,
    val keywords: Keywords,
) {
    val raw: String get() = headline + planning + drawer + body

    val level: Int = headline.indexOfFirst { it != '*' }.let { if (it < 0) headline.length else it }
    val state: String?
    val priority: Char?
    val title: String
    val tags: List<String>

    init {
        var rest = headline.trimEnd('\r', '\n').drop(level).trim()
        val word = rest.substringBefore(' ')
        state = word.takeIf { it in keywords.todo || it in keywords.done }
        if (state != null) rest = rest.drop(word.length).trim()
        val p = PRIORITY.find(rest)
        priority = p?.groupValues?.get(1)?.single()
        if (p != null) rest = rest.drop(p.value.length).trim()
        val t = TAGS.find(rest)
        tags = t?.groupValues?.get(1)?.split(':')?.filter { it.isNotEmpty() } ?: emptyList()
        title = if (t != null) rest.take(t.range.first).trim() else rest
    }

    val scheduled: Timestamp? by lazy { plan("SCHEDULED") }
    val deadline: Timestamp? by lazy { plan("DEADLINE") }
    val closed: Timestamp? by lazy { plan("CLOSED") }
    val properties: List<Property> by lazy {
        drawer.lineSequence().mapNotNull { line ->
            PROPERTY.matchEntire(line.trim())?.let { Property(it.groupValues[1], it.groupValues[2].trim()) }
        }.filterNot { it.name.equals("PROPERTIES", true) || it.name.equals("END", true) }.toList()
    }

    /** Active dates in the title and body. */
    val events: List<TimeRange> by lazy { TimeRange.findActive(title) + TimeRange.findActive(body) }

    val isDone: Boolean get() = keywords.isDone(state)
    val isOpen: Boolean get() = keywords.isTodo(state)
    val isArchived: Boolean get() = ARCHIVE_TAG in tags

    /** The body without blank lines around it. */
    val text: String get() = body.lines().dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.joinToString("\n") { it.trimEnd('\r') }

    fun property(name: String): String? = properties.firstOrNull { it.name.equals(name, true) }?.value

    private fun plan(keyword: String): Timestamp? =
        if (planning.isEmpty()) null
        else Regex("$keyword:\\s*(${Timestamp.PATTERN.pattern})").find(planning)
            ?.let { Timestamp.parse(it.groupValues[1]) }

    private val newline: String get() = if (headline.endsWith("\r\n")) "\r\n" else "\n"
    private fun String.endLine() = if (isEmpty() || endsWith("\n")) this else this + newline

    /** Adds the final line break if the source file had none. */
    fun terminated(): Entry = if (raw.endsWith("\n")) this else parse(raw + newline, keywords)

    fun withKeywords(keywords: Keywords): Entry = if (keywords == this.keywords) this else parse(raw, keywords)

    private fun with(
        headline: String = this.headline, planning: String = this.planning,
        drawer: String = this.drawer, body: String = this.body,
    ): Entry {
        // Every part except the last must end its line.
        val parts = listOf(headline, planning, drawer, body)
        val last = parts.indexOfLast { it.isNotEmpty() }
        val fixed = parts.mapIndexed { i, s -> if (i < last) s.endLine() else s }
        return Entry(fixed[0], fixed[1], fixed[2], fixed[3], keywords)
    }

    fun withHeadline(
        level: Int = this.level, state: String? = this.state, priority: Char? = this.priority,
        title: String = this.title, tags: List<String> = this.tags,
    ): Entry {
        if (level == this.level && state == this.state && priority == this.priority &&
            title == this.title && tags == this.tags
        ) return this
        val head = buildString {
            append("*".repeat(level.coerceAtLeast(1))).append(' ')
            state?.let { append(it).append(' ') }
            priority?.let { append("[#").append(it).append("] ") }
            append(title.replace('\n', ' ').replace('\r', ' ').trim())
        }
        val line = if (tags.isEmpty()) head else {
            val block = tags.joinToString(":", ":", ":")
            // Emacs right-aligns tags at column 77.
            head + " ".repeat((TAG_COLUMN - head.length - block.length).coerceAtLeast(1)) + block
        }
        return with(headline = line + headline.takeLastWhile { it == '\n' || it == '\r' })
    }

    /** Sets or, with a null [stamp], removes one planning date. Other dates stay as they are. */
    fun withPlan(keyword: String, stamp: Timestamp?): Entry {
        val pattern = Regex("""$keyword:\s*(?:${Timestamp.PATTERN.pattern})(?:--(?:${Timestamp.PATTERN.pattern}))?""")
        val found = pattern.find(planning)
        val updated = when {
            found != null && stamp != null -> planning.replaceRange(found.range, "$keyword: $stamp")
            found != null -> {
                val left = planning.removeRange(found.range)
                if (left.isBlank()) "" else {
                    val indent = planning.takeWhile { it == ' ' || it == '\t' }
                    indent + left.trim().replace(Regex(" {2,}"), " ") + planning.takeLastWhile { it == '\n' || it == '\r' }
                }
            }
            stamp == null -> planning
            planning.isBlank() -> "$keyword: $stamp$newline"
            keyword == "CLOSED" -> {
                val indent = planning.takeWhile { it == ' ' || it == '\t' }
                "$indent$keyword: $stamp ${planning.trimStart()}"
            }
            else -> planning.trimEnd() + " $keyword: $stamp" + planning.takeLastWhile { it == '\n' || it == '\r' }
        }
        return with(planning = updated)
    }

    /** Sets or, with a null [value], removes a property. Other lines in the drawer stay as they are. */
    fun withProperty(name: String, value: String?): Entry {
        val clean = value?.replace('\n', ' ')?.replace('\r', ' ')?.trim()
        if (property(name) == clean) return this
        val lines = drawer.splitLines()
        val at = lines.indexOfFirst { PROPERTY.matchEntire(it.trim())?.groupValues?.get(1).equals(name, true) }
        val row = "%-10s %s".format(java.util.Locale.ROOT, ":$name:", clean).trimEnd()
        val updated = when {
            clean == null && at < 0 -> return this
            clean == null -> {
                val left = lines.filterIndexed { i, _ -> i != at }
                if (left.size <= 2) emptyList() else left
            }
            // Keep the name and the spaces after it.
            at >= 0 -> lines.mapIndexed { i, l ->
                val start = PROPERTY_START.find(l)?.value.orEmpty()
                if (i == at) start + (if (start.endsWith(":")) " " else "") + clean + newline else l
            }
            lines.isEmpty() -> listOf(":PROPERTIES:$newline", row + newline, ":END:$newline")
            else -> lines.dropLast(1) + (lines.last().takeWhile { it == ' ' || it == '\t' } + row + newline) + lines.last()
        }
        return with(drawer = updated.joinToString(""))
    }

    /** Replaces the text under the heading and keeps the blank lines around it. */
    fun withText(value: String): Entry {
        if (value == text) return this
        val safe = protect(value.trim('\n', '\r')).replace("\r\n", "\n").replace("\n", newline)
        val trailing = if (text.isEmpty()) "" else
            body.splitLines().takeLastWhile { it.isBlank() }.joinToString("")
        val leading = if (text.isEmpty()) "" else body.splitLines().takeWhile { it.isBlank() }.joinToString("")
        return with(body = if (safe.isBlank()) trailing else leading + safe + newline + trailing)
    }

    fun withBody(value: String): Entry = with(body = value)

    /** Adds a line to the LOGBOOK drawer. New lines go first, as in Emacs. */
    fun withLog(line: String): Entry {
        val lines = body.splitLines()
        val open = lines.indexOfFirst { it.isNotBlank() }
        val updated = if (open >= 0 && lines[open].trim().equals(":LOGBOOK:", true)) {
            lines.take(open + 1) + (line + newline) + lines.drop(open + 1)
        } else listOf(":LOGBOOK:$newline", line + newline, ":END:$newline") + lines
        return with(body = updated.joinToString(""))
    }

    override fun equals(other: Any?): Boolean = other is Entry && raw == other.raw && keywords == other.keywords
    override fun hashCode(): Int = raw.hashCode()
    override fun toString(): String = raw

    companion object {
        const val ARCHIVE_TAG = "ARCHIVE"
        private const val TAG_COLUMN = 77
        private val PRIORITY = Regex("""^\[#([A-Z0-9])]""")
        private val TAGS = Regex("""(?:^|[ \t]+):([\p{L}\p{N}_@#%:]+):$""")
        private val PROPERTY = Regex("""^:(\S+?):(?:\s+(.*)|\s*)$""")
        private val PROPERTY_START = Regex("""^\s*:\S+?:[ \t]*""")
        private val PLANNING = Regex("""^\s*(?:SCHEDULED|DEADLINE|CLOSED):\s*[<\[].*""", RegexOption.DOT_MATCHES_ALL)
        private val TAG_CHARS = Regex("""[^\p{L}\p{N}_@#%]+""")

        fun isHeadline(line: String): Boolean {
            val stars = line.indexOfFirst { it != '*' }
            return stars > 0 && line[stars] == ' '
        }

        /** Turns any text into a valid tag, or returns null if nothing is left. */
        fun cleanTag(text: String): String? = text.trim().replace(TAG_CHARS, "_").trim('_').ifEmpty { null }

        /** Body text can't start a line with "* ", because org reads that as a heading. */
        fun protect(text: String): String =
            text.lines().joinToString("\n") { if (isHeadline(it)) " $it" else it }

        /** Parses one heading and its text. [raw] must start with a heading line. */
        fun parse(raw: String, keywords: Keywords = Keywords()): Entry {
            val lines = raw.splitLines()
            var next = 1
            var planning = ""
            if (lines.getOrNull(next)?.matches(PLANNING) == true) planning = lines[next++]
            var drawer = ""
            if (lines.getOrNull(next)?.trim().equals(":PROPERTIES:", true)) {
                val length = lines.drop(next).indexOfFirst { it.trim().equals(":END:", true) }
                if (length > 0) {
                    drawer = lines.subList(next, next + length + 1).joinToString("")
                    next += length + 1
                }
            }
            return Entry(lines.first(), planning, drawer, lines.drop(next).joinToString(""), keywords)
        }

        fun create(
            level: Int, title: String, state: String? = null, priority: Char? = null,
            tags: List<String> = emptyList(), text: String = "", keywords: Keywords = Keywords(),
        ): Entry = parse("* \n", keywords).withHeadline(level, state, priority, title, tags).withText(text)
    }
}

/** Splits text into lines and keeps each line break, so joining the result gives the same text. */
fun String.splitLines(): List<String> {
    if (isEmpty()) return emptyList()
    val result = ArrayList<String>()
    var start = 0
    while (start < length) {
        val end = indexOf('\n', start)
        if (end < 0) {
            result += substring(start)
            break
        }
        result += substring(start, end + 1)
        start = end + 1
    }
    return result
}
