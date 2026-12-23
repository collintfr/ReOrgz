package com.collintfr.reorgz.core

import kotlin.math.abs
import kotlin.math.pow

/** One color for a dark screen and one for a light screen, as 0xRRGGBB. */
data class Shade(val dark: Int, val light: Int) {
    fun on(isDark: Boolean): Int = if (isDark) dark else light
}

/**
 * The colors that mean something in ReOrgz. They stay the same whatever colors the phone uses, so
 * they stand out from the phone's own colors.
 */
object Palette {
    val todo = Shade(0xF87171, 0xB91C1C)
    val otherState = Shade(0x60A5FA, 0x1D4ED8)
    val done = Shade(0x4ADE80, 0x15753A)
    val late = todo
    val thoughty = Shade(0xA78BFA, 0x6D28D9)
    /** Thoughty's color if the phone itself uses violet. */
    val thoughtySpare = Shade(0x2DD4BF, 0x0C665F)
    val fresh = Shade(0xFACC15, 0x7A5200)
    /** Behind the whole "Late" group, and behind each note in it. */
    val lateBack = Shade(0x3A1717, 0xFFDAD6)
    val lateRow = Shade(0x4A2020, 0xFFEDEA)

    /** The colors that a notebook can have. The names go into the org file. */
    val notebooks: Map<String, Shade> = linkedMapOf(
        "red" to Shade(0xF87171, 0xB91C1C), "orange" to Shade(0xFB923C, 0xB93C0A), "yellow" to Shade(0xFACC15, 0x7A5200), "lime" to Shade(0xA3E635, 0x47700B),
        "green" to Shade(0x4ADE80, 0x15753A), "teal" to Shade(0x2DD4BF, 0x0C665F), "blue" to Shade(0x60A5FA, 0x1D4ED8), "violet" to Shade(0xA78BFA, 0x6D28D9),
        "pink" to Shade(0xF472B6, 0xBE185D), "gray" to Shade(0xA3A3A3, 0x525252),
    )

    fun thoughtyBeside(phone: Int): Shade = hue(phone).let { if (it != null && abs(it - 262) < 32) thoughtySpare else thoughty }

    /** From 0 to 360, or null for a gray. */
    fun hue(color: Int): Int? {
        val (r, g, b) = parts(color)
        val top = maxOf(r, g, b)
        val spread = top - minOf(r, g, b)
        if (spread < 0.06) return null
        val sixth = when (top) { r -> ((g - b) / spread + 6) % 6; g -> (b - r) / spread + 2; else -> (r - g) / spread + 4 }
        return (sixth * 60).toInt()
    }

    /** How well one color shows on another, from 1 to 21. Text needs 4.5. */
    fun contrast(a: Int, b: Int): Double {
        fun light(c: Int) = parts(c).map { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }.let { (r, g, b) -> 0.2126 * r + 0.7152 * g + 0.0722 * b }
        val (low, high) = listOf(light(a), light(b)).sorted()
        return (high + 0.05) / (low + 0.05)
    }

    private fun parts(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255).map { it / 255.0 }
}

/** The names of the icons that a notebook can have. The names go into the org file. */
object NotebookIcons {
    val all = listOf(
        "book", "home", "work", "school", "health", "fitness", "food", "shopping", "money", "travel", "car", "flight", "garden", "pet", "family",
        "friends", "music", "movie", "game", "art", "code", "science", "idea", "star", "heart", "calendar", "mail", "phone", "tools", "inbox",
    )
}

/** Finds the notes that are new or different after another app or Thoughty changed a notebook. */
object Fresh {
    fun between(old: Notebook, new: Notebook): Set<EntryRef> {
        val left = old.doc.entries.groupingBy { it.raw.trimEnd() }.eachCount().toMutableMap()
        return new.doc.entries.indices.filter { i ->
            val raw = new.doc.entries[i].raw.trimEnd()
            val count = left[raw] ?: 0
            if (count > 0) left[raw] = count - 1
            count == 0
        }.map { new.ref(it) }.toSet()
    }
}
