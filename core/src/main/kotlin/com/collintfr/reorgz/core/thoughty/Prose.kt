package com.collintfr.reorgz.core.thoughty

/** One part of a reply. Models write Markdown, and the app shows each part in its own way. */
sealed interface Block {
    data class Heading(val text: String) : Block
    data class Paragraph(val text: String) : Block
    /** [mark] is a number such as "2." or empty for a bullet. */
    data class Item(val mark: String, val depth: Int, val text: String) : Block
    data class Code(val text: String) : Block
}

object Prose {
    private val ITEM = Regex("""^(\s*)(?:[-*+•]|(\d+[.)]))\s+(.*)$""")
    private val HEADING = Regex("""^#{1,6}\s+(.*)$""")
    private val BOLD = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
    private val CODE = Regex("""`([^`\n]+)`""")
    private val LINK = Regex("""(?<!\[)\[([^\]\[\n]+)]\(([^)\s]+)\)""")

    fun blocks(text: String): List<Block> {
        val result = mutableListOf<Block>()
        val lines = mutableListOf<String>()
        fun flush() { if (lines.isNotEmpty()) result += Block.Paragraph(lines.joinToString("\n") { inline(it) }); lines.clear() }
        var code: MutableList<String>? = null
        for (line in text.trim().lines()) {
            val open = code
            if (line.trimStart().startsWith("```")) {
                if (open != null) { result += Block.Code(open.joinToString("\n")); code = null } else { flush(); code = mutableListOf() }
                continue
            }
            if (open != null) { open += line; continue }
            val item = ITEM.find(line)
            val heading = HEADING.find(line)
            when {
                line.isBlank() -> flush()
                heading != null -> { flush(); result += Block.Heading(inline(heading.groupValues[1])) }
                item != null -> { flush(); result += Block.Item(item.groupValues[2], item.groupValues[1].length / 2, inline(item.groupValues[3])) }
                // A table needs letters of one width to line up.
                line.trimStart().startsWith("|") -> { flush(); val last = result.lastOrNull(); if (last is Block.Code) result[result.size - 1] = Block.Code(last.text + "\n" + line) else result += Block.Code(line) }
                else -> lines += line
            }
        }
        flush()
        code?.let { result += Block.Code(it.joinToString("\n")) }
        return result
    }

    /** Changes Markdown's marks to org's, because the app already shows those. */
    private fun inline(text: String): String = text.replace(BOLD) { "*" + (it.groupValues[1] + it.groupValues[2]) + "*" }
        .replace(CODE) { "~" + it.groupValues[1] + "~" }.replace(LINK) { "[[" + it.groupValues[2] + "][" + it.groupValues[1] + "]]" }
}
