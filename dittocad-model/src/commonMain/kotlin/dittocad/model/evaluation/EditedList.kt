package dittocad.model.evaluation

/**
 * A list kept as a tree of short runs, so one with a place given another value shares every run but those on the way to
 * that place: what an edit of one part of a document, or of one feature of a part, makes of the list of them all, for
 * the cost of a few runs of [RUN] whatever the length of the list, never copied whole (change isolation). It is in
 * every way the list it holds. A list is made a tree once ([of]); those set from it are trees already.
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
     * that setting was made of, when any place may have changed.
     */
    fun changedSince(earlier: List<*>?): Set<Int>? =
        setOfNotNull(changed.takeIf { it >= 0 }).takeIf { from != null && ((earlier as? EditedList<*>)?.token ?: earlier) === from }

    private sealed interface Node<T>

    private class Branch<T>(val children: List<Node<T>>) : Node<T>

    private class Run<T>(val values: List<T>) : Node<T>

    override fun get(index: Int): T {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        var node = root
        var level = depth
        while (true) {
            when (node) {
                is Branch -> node = node.children[slot(index, level--)]
                is Run -> return node.values[index and MASK]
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
            val slot = slot(index, level)
            Branch(node.children.toMutableList().also { it[slot] = set(node.children[slot], level - 1, index, value) })
        }
        is Run -> Run(node.values.toMutableList().also { it[index and MASK] = value })
    }

    companion object {
        // Each run, and each branch, holds as many as an Int has bits, as a hash trie's nodes do: a place's index is
        // read BITS bits a level.
        private const val RUN = Int.SIZE_BITS
        private val BITS = RUN.countTrailingZeroBits()
        private const val MASK = RUN - 1

        private fun slot(index: Int, level: Int) = (index ushr (BITS * level)) and MASK

        /** A list of [size] places, each [value]: one run and one branch at each level, shared, whatever its size. */
        fun <T> filled(size: Int, value: T): EditedList<T> {
            var node: Node<T> = Run(List(RUN) { value })
            var depth = 0
            var reach = RUN
            while (reach < size) {
                node = Branch(List(RUN) { node })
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
                nodes = nodes.chunked(RUN) { Branch(it.toList()) }
                depth++
            }
            return EditedList(list.size, depth, nodes.single(), token = list)
        }
    }
}

/** [this] with [value] at [index] instead ([EditedList.setting]): made a tree once, where it is not an edited list already. */
fun <T> List<T>.setting(index: Int, value: T): EditedList<T> = EditedList.of(this).setting(index, value)
