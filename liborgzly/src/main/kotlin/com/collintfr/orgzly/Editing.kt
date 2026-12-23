package com.collintfr.orgzly

/** Colors for the org editor. */
enum class Style { STARS, STATE_OPEN, STATE_DONE, PRIORITY, HEADING, TAG, DATE, KEYWORD, PROPERTY, LINK, BOLD, ITALIC, CODE, COMMENT, BLOCK, CHECKBOX }

data class Span(val range: IntRange, val style: Style)

object Highlighter {
    private val INLINE = listOf(
        Timestamp.PATTERN to Style.DATE,
        Regex("""\[\[[^\]\n]+](?:\[[^\]\n]+])?]|\bhttps?://[^\s>\])]+""") to Style.LINK,
        Regex("""(?<=^|[\s('"{\-])\*[^\s*](?:[^*\n]*[^\s*])?\*(?=$|[\s\-.,:!?;'")}])""") to Style.BOLD,
        Regex("""(?<=^|[\s('"{\-])/[^\s/](?:[^/\n]*[^\s/])?/(?=$|[\s\-.,:!?;'")}])""") to Style.ITALIC,
        Regex("""(?<=^|[\s('"{\-])([=~])[^\s=~](?:[^=~\n]*[^\s=~])?\1(?=$|[\s\-.,:!?;'")}])""") to Style.CODE,
    )
    private val DRAWER = Regex("""^\s*:[\w-]+:(?:\s.*)?$""")
    private val BOX = Regex("""^\s*(?:[-+*]|\d+[.)])\s+(\[[ xX-]])""")
    private val PLAN = Regex("""\b(?:SCHEDULED|DEADLINE|CLOSED|CLOCK):""")

    /** Spans never cross lines, and they stay in file order. */
    fun spans(text: String, keywords: Keywords): List<Span> {
        val result = mutableListOf<Span>()
        var offset = 0
        var block = false
        for (line in text.splitLines()) {
            val content = line.trimEnd('\n', '\r')
            fun add(from: Int, to: Int, style: Style) {
                if (to > from) result += Span(offset + from until offset + to, style)
            }
            fun inline() = INLINE.forEach { (pattern, style) ->
                pattern.findAll(content).forEach { add(it.range.first, it.range.last + 1, style) }
            }
            val trimmed = content.trimStart()
            when {
                Entry.isHeadline(content) -> {
                    block = false
                    val entry = Entry.parse(content, keywords)
                    add(0, entry.level, Style.STARS)
                    add(entry.level, content.length, Style.HEADING)
                    var at = content.indexOfFirst { it != '*' && it != ' ' }.coerceAtLeast(0)
                    entry.state?.let {
                        add(at, at + it.length, if (entry.isDone) Style.STATE_DONE else Style.STATE_OPEN)
                        at += it.length
                    }
                    if (entry.priority != null) content.indexOf("[#", at).let { add(it, it + 4, Style.PRIORITY) }
                    if (entry.tags.isNotEmpty()) add(content.trimEnd().lastIndexOf(' ') + 1, content.trimEnd().length, Style.TAG)
                    inline()
                }
                trimmed.startsWith("#+end_", true) -> { block = false; add(0, content.length, Style.KEYWORD) }
                block -> add(0, content.length, Style.BLOCK)
                trimmed.startsWith("#+") -> { block = trimmed.startsWith("#+begin_", true); add(0, content.length, Style.KEYWORD) }
                trimmed == "#" || trimmed.startsWith("# ") -> add(0, content.length, Style.COMMENT)
                DRAWER.matches(content) -> { add(0, content.length, Style.PROPERTY); inline() }
                else -> {
                    PLAN.findAll(content).forEach { add(it.range.first, it.range.last + 1, Style.KEYWORD) }
                    BOX.find(content)?.groups?.get(1)?.let { add(it.range.first, it.range.last + 1, Style.CHECKBOX) }
                    inline()
                }
            }
            offset += line.length
        }
        return result.sortedBy { it.range.first }
    }
}

enum class Problem { BAD_DATE, OPEN_DRAWER, OPEN_BLOCK, DATES_NOT_UNDER_HEADING, PROPERTIES_NOT_UNDER_HEADING, LEVEL_SKIPPED, END_WITHOUT_REPEAT }

/** A likely mistake on a line, counted from 0. */
data class Warning(val line: Int, val problem: Problem)

object Checker {
    private val LOOSE_DATE = Regex("""(?<![\w<])[<\[]\d{4}-\d{1,2}-\d{1,2}[^>\]\n]*[>\]]""")
    private val DATES = Regex("""^\s*(?:SCHEDULED|DEADLINE):""")

    fun check(text: String, keywords: Keywords): List<Warning> {
        val result = mutableListOf<Warning>()
        val lines = text.split('\n').map { it.trimEnd('\r') }
        var drawer = -1
        var block = -1
        var level = 0
        var sinceHeading = Int.MAX_VALUE
        fun closeOpen() {
            if (drawer >= 0) result += Warning(drawer, Problem.OPEN_DRAWER)
            if (block >= 0) result += Warning(block, Problem.OPEN_BLOCK)
            drawer = -1
            block = -1
        }
        lines.forEachIndexed { i, line ->
            val t = line.trim()
            if (Entry.isHeadline(line)) {
                closeOpen()
                val next = Entry.parse(line, keywords).level
                if (level > 0 && next > level + 1) result += Warning(i, Problem.LEVEL_SKIPPED)
                level = next
                sinceHeading = 0
            } else if (sinceHeading < Int.MAX_VALUE) sinceHeading++
            when {
                t.startsWith("#+begin_", true) -> if (block < 0) block = i
                t.startsWith("#+end_", true) -> block = -1
                block >= 0 -> Unit
                t.equals(":PROPERTIES:", true) || t.equals(":LOGBOOK:", true) -> {
                    val afterDates = sinceHeading == 2 && DATES.containsMatchIn(lines[i - 1])
                    if (t.equals(":PROPERTIES:", true) && level > 0 && sinceHeading != 1 && !afterDates) {
                        result += Warning(i, Problem.PROPERTIES_NOT_UNDER_HEADING)
                    }
                    drawer = i
                }
                t.equals(":END:", true) -> drawer = -1
                DATES.containsMatchIn(line) && sinceHeading != 1 -> result += Warning(i, Problem.DATES_NOT_UNDER_HEADING)
            }
            if (block < 0) LOOSE_DATE.findAll(line).forEach { if (Timestamp.parse(it.value) == null) result += Warning(i, Problem.BAD_DATE) }
        }
        closeOpen()
        var at = Document.parse(text).preamble.count { it == '\n' }
        Document.parse(text).entries.forEach { e ->
            if (e.repeatUntil != null && e.repeats.isEmpty()) result += Warning(at, Problem.END_WITHOUT_REPEAT)
            at += e.raw.count { it == '\n' }
        }
        return result.sortedBy { it.line }
    }
}

/** What the editor knows when it makes suggestions. */
data class Vocabulary(
    val keywords: Keywords = Keywords(),
    val tags: List<String> = emptyList(),
    val properties: List<String> = emptyList(),
    val headings: List<String> = emptyList(),
    val today: java.time.LocalDate = java.time.LocalDate.EPOCH,
)

/** Replaces [replace] with [text]. */
data class Suggestion(val label: String, val text: String, val replace: IntRange)

object Completer {
    private val SETTINGS = listOf(
        "#+TITLE: ", "#+FILETAGS: ", "#+TODO: ", "#+ARCHIVE: ", "#+CATEGORY: ", "#+BEGIN_SRC\n\n#+END_SRC",
        "#+BEGIN_QUOTE\n\n#+END_QUOTE", "#+BEGIN_EXAMPLE\n\n#+END_EXAMPLE",
    )
    private val KNOWN_PROPERTIES = listOf(
        "ID", "CREATED", "CATEGORY", "ARCHIVE", "REPEAT_UNTIL", "ALARM_AT", "ALARM_LEAD", "ALARM_DISMISS",
        "ALARM_SOUND", "ALARM_SNOOZE", "ALARM_DAYS",
    )

    fun suggest(text: String, cursor: Int, words: Vocabulary, limit: Int = 8): List<Suggestion> {
        val at = cursor.coerceIn(0, text.length)
        val start = text.lastIndexOf('\n', at - 1) + 1
        val line = text.substring(start, at)
        fun filter(typed: String, from: Int, options: List<Pair<String, String>>): List<Suggestion> = options
            .filter { it.first.startsWith(typed, true) && !it.second.equals(typed, false) }
            .distinctBy { it.second }.take(limit)
            .map { Suggestion(it.first.lineSequence().first().trim(), it.second, start + from until at) }

        val headline = Entry.isHeadline(line)
        Regex("""\[\[\*?([^\]\n]*)$""").find(line)?.let { m ->
            val typed = m.groupValues[1]
            return words.headings.filter { it.contains(typed, true) }.distinct().take(limit)
                .map { Suggestion(it, "[[*$it]]", start + m.range.first until at) }
        }
        Regex("""[<\[]([\w+-]*)$""").find(line)?.takeIf { !line.endsWith("[") || !headline }?.let { m ->
            if (m.value.startsWith("<") || m.groupValues[1].isNotEmpty()) {
                val open = m.value[0] == '<'
                val dates = listOf("today" to 0L, "tomorrow" to 1L, "in a week" to 7L)
                    .map { (label, days) -> label to Timestamp(words.today.plusDays(days), active = open).toString() }
                return filter(m.groupValues[1], m.range.first, dates)
            }
        }
        if (headline) {
            Regex("""\s:((?:[\p{L}\p{N}_@#%]+:)*)([\p{L}\p{N}_@#%]*)$""").find(line)?.let { m ->
                val used = m.groupValues[1].split(':')
                val typed = m.groupValues[2]
                return filter(typed, line.length - typed.length, words.tags.filter { it !in used }.map { it to "$it:" })
            }
            Regex("""^\*+ (\S*)$""").find(line)?.let { m ->
                return filter(m.groupValues[1], line.length - m.groupValues[1].length, words.keywords.all.map { it to "$it " })
            }
            return emptyList()
        }
        val indent = line.length - line.trimStart().length
        val typed = line.trimStart()
        return when {
            typed.startsWith("#") -> filter(typed, indent, SETTINGS.map { it to it })
            typed.startsWith(":") && typed.indexOf(':', 1) < 0 -> filter(
                typed, indent,
                listOf(":PROPERTIES:" to ":PROPERTIES:\n\n:END:") + (KNOWN_PROPERTIES + words.properties).distinct().map { ":$it:" to ":$it: " },
            )
            typed.length >= 2 && typed.all { it.isUpperCase() } ->
                filter(typed, indent, listOf("SCHEDULED: ", "DEADLINE: ").map { it to it })
            else -> emptyList()
        }
    }
}
