package com.collintfr.orgzly

enum class Keep { MINE, THEIRS, BOTH }

/**
 * Two edits of the same text that can't be joined. [id] stays the same when you merge the same
 * three texts again, so a choice can be applied later.
 */
data class Conflict(val id: String, val path: List<String>, val part: Part, val mine: String, val theirs: String)

enum class Part { HEADING, DATES, PROPERTIES, TEXT, REMOVED_HERE, REMOVED_THERE, FILE_START }

/** [text] uses "mine" for every conflict that has no choice yet. */
data class MergeResult(val text: String, val conflicts: List<Conflict>)

/**
 * Joins two edited copies of a notebook. It matches headings first, then joins each part of an
 * entry on its own. It never drops text silently: if one side removes an entry that the other
 * side edits, it keeps the entry and reports a conflict.
 */
class Merger private constructor(private val choices: Map<String, Keep>) {
    private val conflicts = mutableListOf<Conflict>()
    private val seen = mutableMapOf<String, Int>()

    private class Node(val entry: Entry, val children: List<Node>) {
        val key: String = entry.property("ID")?.let { "id:$it" } ?: "title:${entry.title}"
        val raw: String get() = entry.terminated().raw + children.joinToString("") { it.raw }
    }

    private fun tree(doc: Document?): List<Node> {
        doc ?: return emptyList()
        fun build(range: IntRange): List<Node> {
            val result = mutableListOf<Node>()
            var i = range.first
            while (i <= range.last) {
                val sub = doc.subtree(i)
                result += Node(doc.entries[i], build(i + 1..sub.last))
                i = sub.last + 1
            }
            return result
        }
        return build(doc.entries.indices)
    }

    private fun conflict(path: List<String>, part: Part, mine: String, theirs: String): Keep =
        decide(path, part, mine, theirs) ?: Keep.MINE

    /** Returns the user's choice, or records the conflict and returns null. */
    private fun decide(path: List<String>, part: Part, mine: String, theirs: String): Keep? {
        val name = "$part:${path.joinToString("/")}"
        val count = seen.merge(name, 1, Int::plus)!!
        val id = "$name#$count"
        choices[id]?.let { return it }
        conflicts += Conflict(id, path, part, mine, theirs)
        return null
    }

    /** Pairs nodes with the same key, then pairs renamed nodes whose text is the same. */
    private fun pair(from: List<Node>, to: List<Node>): Map<Node, Node> {
        val result = LinkedHashMap<Node, Node>()
        val free = to.toMutableList()
        fun take(node: Node, test: (Node) -> Boolean) {
            val found = free.firstOrNull(test) ?: return
            free.remove(found)
            result[node] = found
        }
        from.forEach { n -> take(n) { it.raw == n.raw } }
        from.filter { it !in result }.forEach { n -> take(n) { it.key == n.key } }
        from.filter { it !in result }.forEach { n ->
            val rest = n.entry.planning + n.entry.drawer + n.entry.text
            if (rest.isNotBlank() || n.children.isNotEmpty()) take(n) { other ->
                other.entry.planning + other.entry.drawer + other.entry.text == rest &&
                    other.children.map { it.key } == n.children.map { it.key }
            }
        }
        return result
    }

    private fun mergeNodes(base: List<Node>, mine: List<Node>, theirs: List<Node>, path: List<String>): List<Entry> {
        val baseMine = pair(base, mine)
        val baseTheirs = pair(base, theirs)
        val mineBase = baseMine.entries.associate { (b, m) -> m to b }
        val theirsBase = baseTheirs.entries.associate { (b, t) -> t to b }
        val mineTheirs = LinkedHashMap<Node, Node>()
        base.forEach { b ->
            val m = baseMine[b]
            val t = baseTheirs[b]
            if (m != null && t != null) mineTheirs[m] = t
        }
        // Entries that both sides added with the same title.
        pair(mine.filter { it !in mineBase }, theirs.filter { it !in theirsBase }).forEach { (m, t) -> mineTheirs[m] = t }
        val theirsMine = mineTheirs.entries.associate { (m, t) -> t to m }

        // Start from the side that changed the order, then place the other side's entries after
        // the entry that came before them.
        val shared = base.filter { baseMine[it] != null && baseTheirs[it] != null }
        val mineMoved = shared.sortedBy { mine.indexOf(baseMine[it]) } != shared
        val order = mutableListOf<Pair<Node?, Node?>>()
        fun place(first: List<Node>, second: List<Node>, partner: Map<Node, Node>, back: Map<Node, Node>, swap: Boolean) {
            first.forEach { order += if (swap) partner[it] to it else it to partner[it] }
            second.forEachIndexed { i, node ->
                if (node in back) return@forEachIndexed
                val before = second.take(i).lastOrNull()
                val at = if (before == null) 0 else order.indexOfFirst { (m, t) -> (if (swap) m else t) === before } + 1
                order.add(at, if (swap) node to null else null to node)
            }
        }
        val theirsMoved = shared.sortedBy { theirs.indexOf(baseTheirs[it]) } != shared
        if (theirsMoved && !mineMoved) place(theirs, mine, theirsMine, mineTheirs, swap = true)
        else place(mine, theirs, mineTheirs, theirsMine, swap = false)

        return order.flatMap { (m, t) ->
            val b = m?.let { mineBase[it] } ?: t?.let { theirsBase[it] }
            when {
                m != null && t != null -> {
                    val here = path + m.entry.title
                    listOf(mergeEntry(b?.entry, m.entry, t.entry, here)) +
                        mergeNodes(b?.children.orEmpty(), m.children, t.children, here)
                }
                m != null -> keepOrRemove(b, m, path, Part.REMOVED_THERE)
                else -> keepOrRemove(b, t!!, path, Part.REMOVED_HERE)
            }
        }
    }

    private fun flatten(node: Node): List<Entry> = listOf(node.entry) + node.children.flatMap(::flatten)

    /** Handles an entry that only one side still has. */
    private fun keepOrRemove(base: Node?, left: Node, path: List<String>, part: Part): List<Entry> {
        if (base == null) return flatten(left)
        if (base.raw == left.raw) return emptyList()
        val here = path + left.entry.title
        val removedHere = part == Part.REMOVED_HERE
        val keep = decide(here, part, if (removedHere) "" else left.raw, if (removedHere) left.raw else "")
        // With no choice yet, keep the edited entry so that nothing is lost.
        return if (keep == null || keep == Keep.BOTH || (keep == Keep.THEIRS) == removedHere) flatten(left) else emptyList()
    }

    private fun mergeEntry(base: Entry?, mine: Entry, theirs: Entry, path: List<String>): Entry {
        val a = mine.terminated()
        val b = theirs.terminated()
        val o = base?.terminated()
        if (a.raw == b.raw || b.raw == o?.raw) return a
        if (a.raw == o?.raw) return b

        var result = a
        if (a.headline != b.headline && b.headline != o?.headline) {
            result = if (a.headline == o?.headline) result.withHeadlineOf(b) else mergeHeadline(o, a, b, path)
        }
        result = mergeDates(o, result, a, b, path)
        result = mergeProperties(o, result, a, b, path)
        return result.withBody(mergeText(o?.body, a.body, b.body, path, Part.TEXT))
    }

    private fun Entry.withHeadlineOf(other: Entry): Entry =
        withHeadline(state = other.state, priority = other.priority, title = other.title, tags = other.tags)

    private fun <T> pick(base: T, mine: T, theirs: T): Pair<T, Boolean> = when {
        mine == theirs || theirs == base -> mine to false
        mine == base -> theirs to false
        else -> mine to true
    }

    private fun mergeHeadline(o: Entry?, a: Entry, b: Entry, path: List<String>): Entry {
        val (state, stateClash) = pick(o?.state, a.state, b.state)
        val (priority, priorityClash) = pick(o?.priority, a.priority, b.priority)
        val (picked, titleClash) = pick(o?.title, a.title, b.title)
        val title = picked.orEmpty()
        val removed = o?.tags.orEmpty().filter { it !in a.tags || it !in b.tags }
        val tags = (a.tags + b.tags).distinct() - removed.toSet()
        val joined = a.withHeadline(state = state, priority = priority, title = title, tags = tags)
        if (!stateClash && !priorityClash && !titleClash) return joined
        return when (conflict(path, Part.HEADING, a.headline.trim(), b.headline.trim())) {
            Keep.THEIRS -> joined.withHeadline(
                state = if (stateClash) b.state else state,
                priority = if (priorityClash) b.priority else priority,
                title = if (titleClash) b.title else title,
            )
            Keep.MINE -> joined
            Keep.BOTH -> if (titleClash) joined.withHeadline(title = "${a.title} / ${b.title}") else joined
        }
    }

    private fun mergeDates(o: Entry?, target: Entry, a: Entry, b: Entry, path: List<String>): Entry {
        if (a.planning == b.planning || b.planning == o?.planning.orEmpty()) return target
        var result = target
        val clashes = mutableListOf<Pair<String, Timestamp?>>()
        fun one(name: String, get: (Entry) -> Timestamp?) {
            val (value, clash) = pick(o?.let(get), get(a), get(b))
            if (clash) clashes += name to get(b) else if (value != get(a)) result = result.withPlan(name, value)
        }
        one("SCHEDULED") { it.scheduled }
        one("DEADLINE") { it.deadline }
        // Two finish times differ by moments and need no decision. Keep the later one.
        val (closed, both) = pick(o?.closed, a.closed, b.closed)
        val finish = if (both) listOfNotNull(a.closed, b.closed).maxByOrNull { it.start } else closed
        if (finish != a.closed) result = result.withPlan("CLOSED", finish)
        if (clashes.isEmpty()) return result
        val keep = conflict(path, Part.DATES, a.planning.trim(), b.planning.trim())
        return if (keep == Keep.THEIRS) clashes.fold(result) { e, (name, value) -> e.withPlan(name, value) } else result
    }

    private fun mergeProperties(o: Entry?, target: Entry, a: Entry, b: Entry, path: List<String>): Entry {
        if (a.drawer == b.drawer || b.drawer == o?.drawer.orEmpty()) return target
        var result = target
        val clashes = mutableListOf<Property>()
        (a.properties + b.properties + o?.properties.orEmpty()).map { it.name.uppercase() }.distinct().forEach { name ->
            val (value, clash) = pick(o?.property(name), a.property(name), b.property(name))
            when {
                !clash -> if (value != a.property(name)) result = result.withProperty(name, value)
                // A machine writes this one, so take the later value.
                name == Props.LAST_REPEAT -> result = result.withProperty(name, maxOf(a.property(name).orEmpty(), b.property(name).orEmpty()))
                else -> clashes += Property(name, b.property(name).orEmpty())
            }
        }
        if (clashes.isEmpty()) return result
        val keep = conflict(path, Part.PROPERTIES, a.drawer.trim(), b.drawer.trim())
        return if (keep == Keep.THEIRS) clashes.fold(result) { e, p -> e.withProperty(p.name, p.value.ifEmpty { null }) } else result
    }

    private fun mergeText(o: String?, a: String, b: String, path: List<String>, part: Part): String {
        if (a == b || b == o) return a
        if (a == o) return b
        if (a.isBlank() && o == null) return b
        if (b.isBlank() && o == null) return a
        fun String.ended() = if (isEmpty() || endsWith("\n")) this else this + "\n"
        val mine = a.ended()
        val theirs = b.ended()
        Diff.merge(o.orEmpty().ended().splitLines(), mine.splitLines(), theirs.splitLines())?.let { return it.joinToString("") }
        return when (conflict(path, part, a.trimEnd(), b.trimEnd())) {
            Keep.MINE -> mine
            Keep.THEIRS -> theirs
            Keep.BOTH -> mine + theirs
        }
    }

    companion object {
        /** [base] is the last text that both sides had. Pass null if it isn't known. */
        fun merge(
            base: String?, mine: String, theirs: String,
            choices: Map<String, Keep> = emptyMap(), defaults: Keywords = Keywords(),
        ): MergeResult {
            if (mine == theirs || theirs == base) return MergeResult(mine, emptyList())
            if (mine == base) return MergeResult(theirs, emptyList())
            val merger = Merger(choices)
            val o = base?.let { Document.parse(it, defaults) }
            val a = Document.parse(mine, defaults)
            val b = Document.parse(theirs, defaults)
            val preamble = merger.mergeText(o?.preamble, a.preamble, b.preamble, emptyList(), Part.FILE_START)
            val entries = merger.mergeNodes(merger.tree(o), merger.tree(a), merger.tree(b), emptyList())
            val head = if (entries.isEmpty() || preamble.isEmpty() || preamble.endsWith("\n")) preamble else preamble + "\n"
            return MergeResult(head + entries.joinToString("") { it.terminated().raw }, merger.conflicts)
        }
    }
}
