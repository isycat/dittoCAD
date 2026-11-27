package dittocad.model.evaluation

/**
 * A list kept as a tree of short runs, so one with a place given another value, a place taken out or a value put after
 * the last shares every run but those on the way to that place: what an edit of one part of a document, or of one
 * feature of a part, makes of the list of them all, for the cost of a few runs of [RUN] whatever the length of the list,
 * never copied whole (change isolation). Each branch keeps where each of its runs ends, so a run left shorter by a place
 * taken out is found as one full. It is in every way the list it holds. A list is made a tree once ([of]); those made
 * from it are trees already.
 */
class EditedList<T> private constructor(
    override val size: Int,
    // How many levels of branches are above the runs.
    private val depth: Int,
    private val root: Node<T>,
    // Which list this one was set from, by that list's [token], never the list itself, which would hold every list
    // before it; and the place that setting changed.
    private val from: Any? = null,
    private val changed: Int = -1,
    // What stands for this list in those set from it: a list made a tree and not set yet stands for the list it holds.
    private val token: Any = Any(),
) : AbstractList<T>(),
    RandomAccess {
    /**
     * The places whose values the setting that made this changed since [earlier]; null where [earlier] is not the list
     * that setting was made of, or this was made by taking a place out or putting one in, when any place may have changed.
     */
    fun changedSince(earlier: List<*>?): Set<Int>? =
        setOfNotNull(changed.takeIf { it >= 0 }).takeIf { from != null && ((earlier as? EditedList<*>)?.token ?: earlier) === from }

    private sealed interface Node<T> {
        val count: Int
    }

    // [ends] holds where each child's places end, counted from the branch's first.
    private class Branch<T>(val children: List<Node<T>>, val ends: IntArray) : Node<T> {
        override val count: Int get() = if (ends.isEmpty()) 0 else ends.last()

        /** The child holding the [index]-th place, near where it would stand were every child full ([guess]). */
        fun childAt(index: Int, guess: Int): Int {
            var at = guess.coerceAtMost(children.size - 1)
            while (at > 0 && ends[at - 1] > index) at--
            while (ends[at] <= index) at++
            return at
        }

        fun startOf(child: Int): Int = if (child == 0) 0 else ends[child - 1]
    }

    private class Run<T>(val values: List<T>) : Node<T> {
        override val count: Int get() = values.size
    }

    override fun get(index: Int): T {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        var node = root
        var level = depth
        var at = index
        while (true) {
            when (node) {
                is Branch -> {
                    val child = node.childAt(at, slot(at, level--))
                    at -= node.startOf(child)
                    node = node.children[child]
                }
                is Run -> return node.values[at]
            }
        }
    }

    /** This list with [value] at [index] instead: the runs on the way to it alone made again. */
    fun setting(index: Int, value: T): EditedList<T> {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        return EditedList(size, depth, set(root, depth, index, value), token, index)
    }

    private fun set(node: Node<T>, level: Int, index: Int, value: T): Node<T> = when (node) {
        is Branch -> {
            val child = node.childAt(index, slot(index, level))
            val set = set(node.children[child], level - 1, index - node.startOf(child), value)
            Branch(node.children.toMutableList().also { it[child] = set }, node.ends)
        }
        is Run -> Run(node.values.toMutableList().also { it[index] = value })
    }

    /** This list without its [index]-th place, those after it each one place sooner: the runs on the way to it alone made again. */
    fun removing(index: Int): EditedList<T> {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        if (root.count != size) return of(toList()).removing(index)
        val left = remove(root, depth, index) ?: return EditedList(size - 1, 0, Run(emptyList()))
        return EditedList(size - 1, depth, left)
    }

    // [node] without its [index]-th place; null where none is left in it.
    private fun remove(node: Node<T>, level: Int, index: Int): Node<T>? = when (node) {
        is Branch -> {
            val child = node.childAt(index, slot(index, level))
            val left = remove(node.children[child], level - 1, index - node.startOf(child))
            val children = node.children.toMutableList()
            val ends = if (left == null) {
                children.removeAt(child)
                IntArray(node.ends.size - 1) { at -> if (at < child) node.ends[at] else node.ends[at + 1] - 1 }
            } else {
                children[child] = left
                IntArray(node.ends.size) { at -> if (at < child) node.ends[at] else node.ends[at] - 1 }
            }
            if (children.isEmpty()) null else Branch(children, ends)
        }
        is Run -> if (node.values.size == 1) null else Run(node.values.toMutableList().also { it.removeAt(index) })
    }

    /** This list with [value] after its last place: the runs on the way to the end alone made again, a level more where it is full. */
    fun appending(value: T): EditedList<T> {
        if (root.count != size) return of(toList()).appending(value)
        val (last, more) = append(root, depth, value)
        if (more == null) return EditedList(size + 1, depth, last)
        return EditedList(size + 1, depth + 1, Branch(listOf(last, more), intArrayOf(last.count, last.count + more.count)))
    }

    // [node] with [value] after its last place, and the node of the same level holding it where [node] is full.
    private fun append(node: Node<T>, level: Int, value: T): Pair<Node<T>, Node<T>?> = when (node) {
        is Branch -> {
            val lastChild = node.children.size - 1
            val (last, more) = append(node.children[lastChild], level - 1, value)
            val children = node.children.toMutableList().also { it[lastChild] = last }
            when {
                more == null -> Branch(children, node.ends.copyOf().also { it[lastChild]++ }) to null
                children.size < RUN -> Branch(children + more, node.ends + (node.count + more.count)) to null
                else -> Branch(children, node.ends) to Branch(listOf(more), intArrayOf(more.count))
            }
        }
        is Run -> if (node.values.size < RUN) Run(node.values + value) to null else node to path(level, value)
    }

    // A node of [level] levels holding [value] alone.
    private fun path(level: Int, value: T): Node<T> {
        var node: Node<T> = Run(listOf(value))
        repeat(level) { node = Branch(listOf(node), intArrayOf(1)) }
        return node
    }

    companion object {
        // Each run, and each branch, holds up to as many as an Int has bits, as a hash trie's nodes do: where every run
        // before it is full, a place's index is read BITS bits a level.
        private const val RUN = Int.SIZE_BITS
        private val BITS = RUN.countTrailingZeroBits()
        private const val MASK = RUN - 1

        private fun slot(index: Int, level: Int) = (index ushr (BITS * level)) and MASK

        private fun <T> branch(children: List<Node<T>>): Branch<T> {
            val ends = IntArray(children.size)
            var end = 0
            children.forEachIndexed { at, child ->
                end += child.count
                ends[at] = end
            }
            return Branch(children, ends)
        }

        /** A list of [size] places, each [value]: one run and one branch at each level, shared, whatever its size. */
        fun <T> filled(size: Int, value: T): EditedList<T> {
            var node: Node<T> = Run(List(RUN) { value })
            var depth = 0
            var reach = RUN
            while (reach < size) {
                node = branch(List(RUN) { node })
                depth++
                reach *= RUN
            }
            return EditedList(size, depth, node)
        }

        /** [list] as an edited list: made a tree once, where it is not an edited list already. */
        fun <T> of(list: List<T>): EditedList<T> {
            if (list is EditedList<T>) return list
            var nodes: List<Node<T>> = list.chunked(RUN) { Run(it.toList()) }.ifEmpty { listOf(Run(emptyList())) }
            var depth = 0
            while (nodes.size > 1) {
                nodes = nodes.chunked(RUN) { branch(it.toList()) }
                depth++
            }
            return EditedList(list.size, depth, nodes.single(), token = list)
        }
    }
}

/** [this] with [value] at [index] instead ([EditedList.setting]): made a tree once, where it is not an edited list already. */
fun <T> List<T>.setting(index: Int, value: T): EditedList<T> = EditedList.of(this).setting(index, value)

/** [this] without its [index]-th place ([EditedList.removing]): made a tree once, where it is not an edited list already. */
fun <T> List<T>.removing(index: Int): EditedList<T> = EditedList.of(this).removing(index)

/** [this] with [value] after its last place ([EditedList.appending]): made a tree once, where it is not an edited list already. */
fun <T> List<T>.appending(value: T): EditedList<T> = EditedList.of(this).appending(value)
