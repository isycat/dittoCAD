package dittocad.kernel.topology

import dittocad.kernel.math.Aabb
import kotlin.concurrent.Volatile
import kotlin.math.sqrt

internal val Face.closedBand: Boolean
    get() = loops.size == 2 && loops.all { it.coedges.size == 1 && it.coedges.single().edge.isClosed }

private fun Face.separationSquare(): Double {
    val delta = loops.last().coedges.single().startVertex.position - loops.first().coedges.single().startVertex.position
    return delta dot delta
}

private fun Face.metAtRest(linear: Double): Boolean = separationSquare().let { it <= linear * sqrt(it) }

/**
 * A body's faces in its order, held in a tree of short runs that is never changed, only made again where faces are
 * made anew: a body made from another by changing a few faces shares every run but those few with it, and making it
 * costs the faces changed and the height of the tree, never the whole list. Each run is found by the [Rank] of its first
 * face, so a face is found by its own rank; within its run, by itself.
 */
internal sealed class Runs {
    abstract val shortestSquare: Double
    abstract val longest: Double

    // A band passes at rest only if its squared separation is at most the tolerance times its length.
    fun bandsWithin(linear: Double): Sequence<Face> = if (shortestSquare > linear * longest) {
        emptySequence()
    } else {
        when (this) {
            is Run -> faces.asSequence().filter { it.closedBand && it.metAtRest(linear) }
            is Fork -> runs.asSequence().flatMap { it.bandsWithin(linear) }
        }
    }

    abstract val size: Int

    abstract val eulerFaces: Int

    abstract val first: Rank

    /** The node's faces, or its runs. */
    private val parts: List<Any> get() = when (this) {
        is Run -> faces.asList()
        is Fork -> runs.asList()
    }

    /** A box holding each of its faces whole ([Face.extent]): made once for a node, which every tree holding it shares. */
    val extent: Aabb by lazy {
        parts.map { part -> if (part is Runs) part.extent else (part as Face).extent }.reduce(Aabb::union)
    }

    val bounds: Aabb by lazy {
        parts.map { part -> if (part is Runs) part.bounds else (part as Face).bounds }.reduce(Aabb::union)
    }

    /** Whether every face in this node has at least one loop: made once for a node, shared across carried bodies. */
    val bounded: Boolean by lazy {
        parts.all { part -> if (part is Runs) part.bounded else (part as Face).loops.isNotEmpty() }
    }

    @Volatile
    private var strayCached: Double = Double.NaN

    @Volatile
    private var heldStrayCached: Double = Double.NaN

    /** How far its faces' edges stray from them, or their corners from the edges, at most: made once for a node. */
    val strayMost: Double
        get() {
            val cached = strayCached
            if (!cached.isNaN()) return cached
            val computed = parts.maxOf { part ->
                if (part is Runs) {
                    part.strayMost
                } else {
                    (part as Face).let { face ->
                        face.rimIndex?.most ?: maxOf(face.strays.values.maxOrNull() ?: 0.0, face.edges.maxOfOrNull { it.endGap } ?: 0.0)
                    }
                }
            }
            strayCached = computed
            return computed
        }

    /** Greatest edge stray or end gap within [LOOSEST_FIT] across its faces: shared across carried bodies as [strayMost]. */
    val heldStrayMost: Double
        get() {
            val cached = heldStrayCached
            if (!cached.isNaN()) return cached
            val computed = parts.maxOf { part ->
                if (part is Runs) {
                    part.heldStrayMost
                } else {
                    val face = part as Face
                    face.rimIndex?.let { return@maxOf it.most }
                    val faceMax = face.strays.values.filter { it <= LOOSEST_FIT }.maxOrNull() ?: 0.0
                    val edgeMax = face.edges.asSequence().map { it.endGap }.filter { it <= LOOSEST_FIT }.maxOrNull() ?: 0.0
                    maxOf(faceMax, edgeMax)
                }
            }
            heldStrayCached = computed
            return computed
        }

    class Run(val faces: Array<Face>, override val first: Rank) : Runs() {
        override val shortestSquare: Double = faces.minOf { if (it.closedBand) it.separationSquare() else Double.POSITIVE_INFINITY }
        override val longest: Double = sqrt(faces.maxOf { if (it.closedBand) it.separationSquare() else 0.0 })
        override val size: Int get() = faces.size
        override val eulerFaces: Int = faces.sumOf { 2 - it.loops.size }
    }

    class Fork(val runs: Array<Runs>) : Runs() {
        override val shortestSquare: Double = runs.minOf(Runs::shortestSquare)
        override val longest: Double = runs.maxOf(Runs::longest)
        override val size: Int = runs.sumOf { it.size }
        override val eulerFaces: Int = runs.sumOf { it.eulerFaces }
        override val first: Rank get() = runs[0].first
    }

    companion object {
        // A run, and a fork's runs, are as many as a trie's branch has slots: any number past one keeps the height a
        // logarithm of the faces; this one keeps a run's faces in one short array.
        private val MOST = Int.SIZE_BITS

        /** The tree of [faces], in that order, each run told by [rankOf] its first face. */
        fun of(faces: List<Face>, rankOf: (Face) -> Rank): Runs? = forked(
            faces.chunked(MOST).map { chunk -> Run(chunk.toTypedArray(), rankOf(chunk[0])) },
        )

        private fun forked(runs: List<Runs>): Runs? = when {
            runs.isEmpty() -> null
            runs.size == 1 -> runs[0]
            else -> forked(runs.chunked(MOST).map { Fork(it.toTypedArray()) })
        }

        /**
         * [tree] with the faces of the run where [rank] would stand changed by [change], given the run's faces and where
         * [rank]'s face stands among them (-1 where it is past them all); [rankOf] tells each face's rank.
         */
        fun changed(tree: Runs?, rank: Rank, rankOf: (Face) -> Rank, change: (Array<Face>) -> List<Face>): Runs? {
            if (tree == null) return of(change(emptyArray()), rankOf)
            return forked(changedIn(tree, rank, rankOf, change))
        }

        private fun changedIn(node: Runs, rank: Rank, rankOf: (Face) -> Rank, change: (Array<Face>) -> List<Face>): List<Runs> =
            when (node) {
                is Run -> change(node.faces).chunked(MOST).map { chunk -> Run(chunk.toTypedArray(), rankOf(chunk[0])) }
                is Fork -> {
                    val at = node.runs.indexOfLast { it.first <= rank }.coerceAtLeast(0)
                    val now = node.runs.take(at) + changedIn(node.runs[at], rank, rankOf, change) + node.runs.drop(at + 1)
                    now.chunked(MOST).map { Fork(it.toTypedArray()) }
                }
            }

        fun get(node: Runs, index: Int): Face = when (node) {
            is Run -> node.faces[index]
            is Fork -> {
                var at = index
                val run = node.runs.first { run -> (at < run.size).also { inside -> if (!inside) at -= run.size } }
                get(run, at)
            }
        }

        /**
         * The runs of [now] that [was] does not share, in order: what two trees hold alike is one node of both where the
         * one was made from the other ([changed]), found under the same rank, and nothing under it is looked at.
         */
        fun since(now: Runs, was: Runs?): Sequence<Run> = when {
            was != null && holds(was, now) -> emptySequence()
            now is Fork -> now.runs.asSequence().flatMap { since(it, was) }
            else -> sequenceOf(now as Run)
        }

        /** Whether [node] is a node of [tree]: it stands where its first face does. */
        private fun holds(tree: Runs, node: Runs): Boolean =
            generateSequence(tree) { on -> (on as? Fork)?.runs?.lastOrNull { it.first <= node.first } }.any { it === node }

        fun forEach(node: Runs?, action: (Face) -> Unit) {
            when (node) {
                null -> Unit
                is Run -> node.faces.forEach(action)
                is Fork -> node.runs.forEach { forEach(it, action) }
            }
        }
    }
}

/**
 * The faces of a body made from another by changing a few ([carriedBody]), read from the tree of runs ([Runs]) it shares
 * with that body. Every face read is counted ([FaceReads]): a body's own work is counted so, never timed.
 */
internal class RunFaces(tree: Runs?) : AbstractList<Face>() {
    // Made again, the same faces in the same order, only when the body's ranks are made anew after rest ([Ranked.of]).
    @Volatile
    var tree: Runs? = tree

    override val size: Int get() = tree?.size ?: 0

    override fun get(index: Int): Face {
        FaceReads.faces++
        val runs = tree
        if (runs == null || index !in 0 until runs.size) throw IndexOutOfBoundsException("face $index of $size")
        return Runs.get(runs, index)
    }

    override fun iterator(): Iterator<Face> = sequence {
        val stack = ArrayDeque<Runs>().apply { tree?.let(::addLast) }
        while (stack.isNotEmpty()) {
            when (val node = stack.removeLast()) {
                is Runs.Run -> node.faces.forEach { face ->
                    FaceReads.faces++
                    yield(face)
                }
                is Runs.Fork -> node.runs.indices.reversed().forEach { stack.addLast(node.runs[it]) }
            }
        }
    }.iterator()
}

/** The faces read from carried bodies' face lists ([RunFaces]): work, counted and never timed. */
internal object FaceReads {
    @Volatile
    var faces = 0L
}

/**
 * The faces of this body that [before] does not hold, in this one's order. Of two bodies one of which was made from the
 * other ([carriedBody]), only the runs they do not share are looked at, whatever else they hold; of any others every
 * face. The faces told are counted as read, not those of the same runs passed over, fewer than a run holds.
 */
internal fun Body.facesSince(before: Body): List<Face> {
    val tree = (faces as? RunFaces)?.tree ?: ranksHeld.takeIf { before.faces is RunFaces && it.isInitialized() }?.value?.runs
    if (tree == null) return faces.filterNot(before::holds)
    val was = before.ranksHeld.value.runs
    return Runs.since(tree, was).flatMap { it.faces.asSequence() }.filterNot(before::holds).toList().also { FaceReads.faces += it.size }
}

/** Whether [facesSince] in both directions between this body and [other] diffs shared run trees rather than walking every face. */
internal fun Body.tracksFacesSince(other: Body): Boolean = faces is RunFaces && (other.faces is RunFaces || other.ranksHeld.isInitialized())
