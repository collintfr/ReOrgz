package com.collintfr.orgzly

enum class Side { SAME, REMOVED, ADDED }

data class DiffLine(val side: Side, val text: String)

object Diff {
    /** Pairs of matching positions in [a] and [b], in order. */
    fun <T> matches(a: List<T>, b: List<T>): List<Pair<Int, Int>> {
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val n = a.size - head - tail
        val m = b.size - head - tail
        val middle = ArrayList<Pair<Int, Int>>()
        // Very large rewrites count as one change, so this never needs too much memory.
        if (n > 0 && m > 0 && n.toLong() * m <= 4_000_000L) {
            val best = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
                best[i][j] = if (a[head + i] == b[head + j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
            }
            var i = 0
            var j = 0
            while (i < n && j < m) when {
                a[head + i] == b[head + j] -> middle += (head + i++) to (head + j++)
                best[i + 1][j] >= best[i][j + 1] -> i++
                else -> j++
            }
        }
        return List(head) { it to it } + middle + List(tail) { (a.size - tail + it) to (b.size - tail + it) }
    }

    fun lines(before: String, after: String): List<DiffLine> {
        val a = before.splitLines()
        val b = after.splitLines()
        val result = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        fun line(side: Side, text: String) { result += DiffLine(side, text.trimEnd('\n', '\r')) }
        for ((x, y) in matches(a, b) + (a.size to b.size)) {
            while (i < x) line(Side.REMOVED, a[i++])
            while (j < y) line(Side.ADDED, b[j++])
            if (i < a.size && j < b.size) {
                line(Side.SAME, a[i++])
                j++
            }
        }
        return result
    }

    /** Merges two edits of the same lines. Returns null if the edits overlap. */
    fun merge(base: List<String>, ours: List<String>, theirs: List<String>): List<String>? {
        if (ours == base || ours == theirs) return theirs
        if (theirs == base) return ours
        val o = matches(base, ours).toMap()
        val t = matches(base, theirs).toMap()
        val result = mutableListOf<String>()
        var b = 0
        var i = 0
        var j = 0
        while (true) {
            // Find the next base line that both sides kept.
            var anchor = b
            while (anchor < base.size && (anchor !in o || anchor !in t)) anchor++
            val oEnd = if (anchor < base.size) o.getValue(anchor) else ours.size
            val tEnd = if (anchor < base.size) t.getValue(anchor) else theirs.size
            val was = base.subList(b, anchor)
            val mine = ours.subList(i, oEnd)
            val other = theirs.subList(j, tEnd)
            result += when {
                mine == was || mine == other -> other
                other == was -> mine
                else -> return null
            }
            if (anchor == base.size) return result
            result += base[anchor]
            b = anchor + 1
            i = oEnd + 1
            j = tEnd + 1
        }
    }
}
