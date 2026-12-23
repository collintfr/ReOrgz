package com.collintfr.reorgz.core.thoughty

import com.collintfr.orgzly.Diff
import com.collintfr.orgzly.DiffLine
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Side
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil

/** An old and a new value. For a new note, both are the same. */
data class Values<T>(val old: T, val new: T) {
    val changed: Boolean get() = old != new
}

/** A change to one note, in the parts that a person knows: title, dates, tags and text. */
data class Preview(
    val title: Values<String>, val state: Values<String?>, val priority: Values<Char?>,
    val start: Values<Timestamp?>, val due: Values<Timestamp?>, val lastDate: Values<java.time.LocalDate?>,
    val tags: List<Pair<String, Side>>, val properties: List<Pair<String, Values<String?>>>, val text: List<DiffLine>,
    /** Notes under this one. They move or go with it. */
    val inside: Int,
) {
    val changesText: Boolean get() = text.any { it.side != Side.SAME }
    val isEmpty: Boolean
        get() = listOf(title, state, priority, start, due, lastDate).none { it.changed } && tags.all { it.second == Side.SAME } && properties.none { it.second.changed } && !changesText

    companion object {
        fun of(change: Change): Preview? {
            val old = Document.parse(change.before).entries
            val new = Document.parse(change.after).entries
            val b = new.firstOrNull() ?: old.firstOrNull() ?: return null
            return of(if (change.kind == ChangeKind.UPDATE) old.firstOrNull() ?: b else b, b).copy(inside = maxOf(old.size, new.size) - 1)
        }

        fun of(a: Entry, b: Entry): Preview {
            val names = (a.properties + b.properties).map { it.name.uppercase() }.distinct() - "REPEAT_UNTIL"
            return Preview(
                Values(a.title, b.title), Values(a.state, b.state), Values(a.priority, b.priority),
                Values(a.scheduled, b.scheduled), Values(a.deadline, b.deadline), Values(a.repeatUntil, b.repeatUntil),
                a.tags.map { it to if (it in b.tags) Side.SAME else Side.REMOVED } + (b.tags - a.tags.toSet()).map { it to Side.ADDED },
                names.map { it to Values(a.property(it), b.property(it)) },
                if (a.text == b.text) a.text.lines().map { DiffLine(Side.SAME, it) }.filter { a.text.isNotEmpty() } else Diff.lines(a.text, b.text),
                inside = 0,
            )
        }
    }
}
