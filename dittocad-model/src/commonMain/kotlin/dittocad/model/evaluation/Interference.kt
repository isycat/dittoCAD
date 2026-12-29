package dittocad.model.evaluation

import dittocad.kernel.Tasks
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.FacesNear
import dittocad.kernel.boolean.lessTouching
import dittocad.kernel.boolean.likelyWork
import dittocad.kernel.boolean.touchAtBore
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.letGoOfReads
import dittocad.kernel.topology.provenInside
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.transformedAlike
import dittocad.kernel.topology.unsearched
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.numbers.Order
import dittocad.numbers.Real
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Parts [a] and [b] taking up the same space, [volume] cubic millimetres of it, where [overlap] is, in the document, its
 * thickest piece [thickness] millimetres thick on average.
 */
data class Collision(val a: PartId, val b: PartId, val volume: Double, val overlap: List<Body>, val thickness: Double = 0.0)

/** What asking whether two parts collide came to: never a guess where they were not compared to the end. */
sealed interface CollisionAnswer {
    /**
     * Compared to the end: [collision] where the two take up the same space thicker than the document's overlap warning
     * threshold, null where they do not; where a screw of one is in a tapped hole of the other, each [threaded] band
     * where its thread engages, which is no collision; and where they overlap no thicker than the threshold, [thinner].
     */
    data class Compared(val collision: Collision?, val threaded: List<Body> = emptyList(), val thinner: Collision? = null) : CollisionAnswer

    /** Not compared: whoever asked wanted the answer no more before it was had. */
    data object Dropped : CollisionAnswer

    /**
     * Taking up the same space for sure, as their meshes show, how much not yet worked out: a collision at any threshold of
     * nothing, its overlap measured once asked to its end ([Candidates.asked], settling not).
     */
    data object Overlapping : CollisionAnswer

    /** Not compared: the kernel could not intersect two of their bodies, as [failure] says. */
    data class Refused(val failure: Failure) : CollisionAnswer
}

/** Where a document's parts, placed, take up the same space. */
object Interference {
    /**
     * Each two of [document]'s parts whose bodies, as [bodiesOf] gives them in each part's own coordinates, placed as
     * [placements] says, overlap thicker than [threshold] millimetres: at nothing, every overlap there is; faces that
     * only touch overlap by nothing. Bodies whose boxes do not meet are not compared; a pair the kernel cannot intersect
     * is left out here, and said by [Candidates.asked].
     */
    fun of(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        placements: Map<PartId, Transform>,
        threshold: Real = Real.ZERO,
    ): List<Collision> = candidates(document, bodiesOf, placements, threshold = threshold).let { found ->
        found.pairs.mapNotNull { found.collisionOf(it) }
    }

    /**
     * [document]'s parts placed as [placements] says, their bodies as [bodiesOf] gives them, and the pairs of them whose
     * boxes meet: the only pairs that may collide, each to be asked on its own ([Candidates.collisionOf]), so a search of many
     * parts can be stopped or let other work go first between any two pairs. Where [before] found them, each part made
     * as [madeOf] says, only the parts made anew or moved since are held against the others ([PartBoxes]); where the
     * parts' evaluations come from [made], edited from what [before]'s came from, only the parts that edit changed are
     * looked at.
     */
    fun candidates(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        placements: Map<PartId, Transform>,
        meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        threshold: Real = Real.ZERO,
        meshTolerance: Double = 0.0,
        madeOf: (PartId) -> Any = bodiesOf,
        before: PartBoxes? = null,
        made: Map<PartId, *>? = null,
    ): Candidates {
        val boxes = PartBoxes.of(document, madeOf, bodiesOf, placements, before, made)
        // Only the parts of a pair are ever asked of: a part moved costs no body moved until a pair of it is asked.
        return Candidates(placements, boxes, meshOf, threshold, meshTolerance)
    }

    /** [box] carried by [at]: the box round its eight corners moved, as large as the box it was or larger. */
    internal fun placedBox(box: Aabb, at: Transform): Aabb = if (at ==
        Transform.IDENTITY
    ) {
        box
    } else {
        box.corners.map(at::point).let { corners -> corners.drop(1).fold(Aabb(corners[0], corners[0]), Aabb::including) }
    }

    /**
     * Parts' bodies, placed as [placements] says when first asked, and the [pairs] of parts whose boxes
     * meet. Two bodies whose meshes, by [meshOf], come nowhere near each other are never intersected exactly
     * ([MeshOverlap]). A pin seated in a matching bore is shown clear without intersecting either.
     */
    class Candidates internal constructor(
        private val placements: Map<PartId, Transform>,
        /** The parts' boxes, which the next search starts from ([PartBoxes.of]). */
        val boxes: PartBoxes,
        private val meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        private val threshold: Real = Real.ZERO,
        private val meshTolerance: Double = 0.0,
    ) {
        /** The pairs of parts whose boxes meet. */
        val pairs: List<Pair<PartId, PartId>> get() = boxes.pairs

        private val reads = KeyedSlots<PartId, Read> { Read(it) }

        private inner class Read(val id: PartId) {
            val prepared by lazy { Prepared(id) }
        }

        private inner class Prepared(id: PartId) {
            val bodies = boxes.volumesOf(id).laidOut()
            val shapes = bodies.map { Shape(id, it) }
            val meshes = bodies.associateWith { PlacedMesh(id, it) }
            val placedBoxes = bodies.associateWith { PlacedBox() }
        }

        // Publish the lazy value first so workers sharing a part lay out its bodies only once.
        private fun prepared(id: PartId): Prepared = reads.of(id).prepared

        private fun read(id: PartId) = reads.existing(id)?.prepared

        // How near one mesh must come to the other for the two to be intersected exactly: within what the two meshes may
        // each be off their solids, whatever the threshold, so an overlap thinner than the threshold is still found and
        // counted, never passed over unsaid.
        private val near = 2 * meshTolerance

        /**
         * The bodies placed for one worker of those that ask pairs side by side ([asked]), each worker's its own: a
         * body keeps what its searches found on its surfaces, and two threads never share one. The first is placed as
         * the parts have them, a part that stands where it was drawn by its own bodies; the others each by a copy.
         */
        private inner class Worker(val copies: Boolean) {
            val placed = LinkedHashMap<PartId, List<Pair<Body, Body>>>()

            /** Where this worker's looks at two meshes write their numbers ([MeshOverlap.Room]). */
            val room = MeshOverlap.Room()

            // Each body as its part has it, and placed where the part stands, its surfaces reading their shapes as one.
            @OptIn(ExperimentalAtomicApi::class)
            fun placedOf(part: PartId): List<Pair<Body, Body>> = placed.getOrPut(part) {
                val at = placements[part] ?: Transform.IDENTITY
                val data = prepared(part)
                data.bodies.zip(data.shapes) { body, shape ->
                    body to
                        if (at == Transform.IDENTITY &&
                            !copies
                        ) {
                            body
                        } else {
                            body.transformedAlike(at, shape.get(), data.placedBoxes.getValue(body).faces)
                        }
                }.also { placedSoFar.addAndFetch(it.size) }
            }

            /**
             * Lets go of every part's bodies but [pair]'s, before the pair is asked: a worker holds two parts' at most,
             * however many it has asked. Held until no pair left was of them, each worker came to hold a copy of most of
             * the assembly, as many copies as workers: on the RC buggy, 2.0 GB live at four workers, 1.5 GB so (2026-11-26),
             * the search no slower, for what a copy finds on its surfaces is little used again by the next pair.
             */
            fun holdingOnly(pair: Pair<PartId, PartId>) {
                placed.keys.retainAll(setOf(pair.first, pair.second))
            }
        }

        /**
         * A body placed where its part stands, made once whichever worker asks first and never searched itself: what
         * each worker's own placed copy reads of its surfaces' shapes, it reads as this one's do ([transformedAlike]).
         * Where the part stands where it was drawn, the body itself.
         */
        @OptIn(ExperimentalAtomicApi::class)
        private inner class Shape(val part: PartId, val body: Body) {
            private val kept = AtomicReference<Body?>(null)

            fun get(): Body = kept.load() ?: run {
                val at = placements[part] ?: Transform.IDENTITY
                kept.compareAndSet(null, if (at == Transform.IDENTITY) body else body.transformed(at))
                checkNotNull(kept.load())
            }

            fun drop() {
                kept.store(null)
            }

            /** Lets go of what was read of its surfaces' shapes, where it is a copy: a part's own body its caller's to let go of. */
            fun letGoOfReads() {
                kept.load()?.takeIf { it !== body }?.letGoOfReads()
            }
        }

        /**
         * A body's mesh placed where its part stands: placed once however many pairs it is in and whichever worker asks,
         * since a placed mesh is only read; let go once no pair left to ask is of its part ([letGo]). Each worker
         * placed every mesh of its own once, as many copies as workers of every part's triangles. Its triangles are
         * those of every part placing the same mesh ([SharedTriangles]).
         */
        @OptIn(ExperimentalAtomicApi::class)
        private inner class PlacedMesh(val part: PartId, val body: Body) {
            private val kept = AtomicReference<Any?>(null)

            fun get(): MeshOverlap.Placed? {
                kept.load()?.let { return (it as? Using)?.placed }
                val made = placed()
                // Placed by another worker meanwhile: that one is read, and this one's triangles let go.
                if (!kept.compareAndSet(null, made)) (made as? Using)?.let(::release)
                return ((kept.load() ?: made) as? Using)?.placed
            }

            private fun placed(): Any = meshOf(part, body)?.let { mesh ->
                val shared = sharedTriangles.of(mesh)
                Using(shared, MeshOverlap.Placed(shared.triangles, placements[part] ?: Transform.IDENTITY))
            } ?: NO_MESH

            fun drop() {
                (kept.exchange(null) as? Using)?.let(::release)
            }

            private fun release(using: Using) = sharedTriangles.release(using.shared)
        }

        /** A placed mesh and the triangles it reads, shared with every other part placing the same mesh. */
        private class Using(val shared: SharedTriangles.Held, val placed: MeshOverlap.Placed)

        private val sharedTriangles = SharedTriangles(boxes.paired.size)

        /** How many meshes' triangles this search made so far: one a mesh however many parts place it (work counted). */
        val trianglesMade: Int get() = sharedTriangles.made

        /** How many meshes' triangles this search holds now: none of parts no pair left reads. */
        val trianglesHeld: Int get() = sharedTriangles.held

        /**
         * A body's box placed where its part stands, and its faces', worked out on the first copy placed and given every
         * copy after ([transformedAlike]): each worker's copy is placed alike, so each has the same boxes. A worker places
         * a part's bodies again for each pair it asks, and working out every copy's boxes anew, each edge's extremes, was
         * a sixth of the RC buggy's collision search's garbage (2026-12-01).
         */
        @OptIn(ExperimentalAtomicApi::class)
        private inner class PlacedBox {
            private val kept = AtomicReference<Pair<Aabb, List<Aabb>>?>(null)

            /** The faces' boxes, where a copy has worked them out. */
            val faces: List<Aabb>? get() = kept.load()?.second

            fun of(placed: Body): Aabb = kept.load()?.first ?: placed.bounds.also {
                boxesSoFar.incrementAndFetch()
                kept.compareAndSet(null, it to placed.faces.map { face -> face.bounds })
            }

            fun drop() {
                kept.store(null)
            }
        }

        /**
         * The box of [placed], a body of [part] placed where it stands, as [own] has it before it is placed: a copy's as
         * the first copy's, the body's own where it stands unmoved and is not copied.
         */
        private fun boxOf(part: PartId, own: Body, placed: Body): Aabb =
            if (placed === own) own.bounds else prepared(part).placedBoxes.getValue(own).of(placed)

        @OptIn(ExperimentalAtomicApi::class)
        private val boxesSoFar = AtomicInt(0)

        /** How many placed bodies' boxes were worked out so far: one a body, however many pairs and workers ask it (work counted). */
        @OptIn(ExperimentalAtomicApi::class)
        val boxesWorkedOut: Int get() = boxesSoFar.load()

        private val workers = arrayListOf(Worker(copies = false))

        /** How many workers may ask pairs side by side, each its own [asked]: made here, on the asking thread, before they start. */
        fun workers(count: Int) {
            while (workers.size < count) workers += Worker(copies = true)
        }

        /**
         * Lets the [worker]-th go of its bodies placed of [parts]: asked on the asking thread while that worker asks
         * nothing, once no pair left to ask is of them. Each worker holds what its searches found on its own copies, and
         * several workers holding every part's at once is several times the memory of one.
         */
        fun letGo(worker: Int, parts: Collection<PartId>) {
            if (worker < workers.size) parts.forEach { workers[worker].placed.remove(it) }
        }

        /**
         * Lets go of the meshes and bodies placed of [part] that the workers share, once no pair left to ask is of it:
         * each worker's own copies it lets go of itself ([letGo]), once it asks nothing.
         */
        fun letGo(part: PartId) {
            val data = read(part) ?: return
            data.meshes.values.forEach(PlacedMesh::drop)
            data.shapes.forEach(Shape::drop)
            data.placedBoxes.values.forEach(PlacedBox::drop)
        }

        /**
         * Lets go of what was read of the shapes of [part]'s bodies placed where the part stands, which every worker's copy
         * reads as one ([Shape]): asked on the asking thread while no worker asks a pair of it. A part's own bodies, where
         * it stands where it was drawn, are the caller's to let go of.
         */
        fun letGoOfReads(part: PartId) {
            read(part)?.shapes?.forEach(Shape::letGoOfReads)
        }

        @OptIn(ExperimentalAtomicApi::class)
        private val exactSoFar = AtomicInt(0)

        @OptIn(ExperimentalAtomicApi::class)
        private val apartSoFar = AtomicInt(0)

        /** How many pairs of bodies were intersected exactly so far: work, counted. */
        @OptIn(ExperimentalAtomicApi::class)
        val exact: Int get() = exactSoFar.load()

        /** How many pairs of bodies whose boxes meet their meshes found apart, never intersected exactly. */
        @OptIn(ExperimentalAtomicApi::class)
        val apart: Int get() = apartSoFar.load()

        @OptIn(ExperimentalAtomicApi::class)
        private val placedSoFar = AtomicInt(0)

        /** How many bodies the workers hold placed, each its own copies: those of the pair each asked last, at most. */
        val bodiesHeld: Int get() = workers.sumOf { worker -> worker.placed.values.sumOf { it.size } }

        /** How many bodies were moved to where their parts stand so far: none until a pair is asked (work counted). */
        @OptIn(ExperimentalAtomicApi::class)
        val bodiesPlaced: Int get() = placedSoFar.load()

        /** Whether [one] of part [a] and [other] of part [b], as each part has them, may take up the same space. */
        @OptIn(ExperimentalAtomicApi::class)
        private fun mayMeet(a: PartId, one: Body, b: PartId, other: Body, room: MeshOverlap.Room): Boolean {
            val first = prepared(a).meshes.getValue(one).get()
            val second = prepared(b).meshes.getValue(other).get()
            // The meshes are looked at first: most pairs are far apart, and looking makes next to no garbage.
            if (first != null && second != null && !MeshOverlap.mayOverlap(first, second, near, room)) {
                apartSoFar.incrementAndFetch()
                return false
            }
            return !touchAtBore(one, placements[a] ?: Transform.IDENTITY, other, placements[b] ?: Transform.IDENTITY)
        }

        /**
         * Whether the two parts of [pair] surely take up the same space, where any overlap is a collision (a threshold of
         * nothing): a point their meshes show likely within both that the kernel proves inside both solids
         * ([MeshOverlap.provenDeep], [provenInside]), and no screw's cylinder of either on one axis with a threaded hole's
         * of the other, whose engagement is no collision and only the overlap itself tells ([Threads.mayEngage]). The RC buggy's search
         * spent nine tenths of its time making the overlap of parts its meshes already showed collided.
         */
        private fun surelyOverlapping(pair: Pair<PartId, PartId>, by: Worker): Boolean {
            if (meshTolerance <= 0.0 || threshold.compare(Real.ZERO) != Order.Equal) return false
            val (a, b) = pair
            return by.placedOf(a).any { one ->
                by.placedOf(b).any { other ->
                    boxOf(b, other.first, other.second).overlaps(boxOf(a, one.first, one.second)) && surely(a to one, b to other) &&
                        !Threads.mayEngage(one.second, other.second)
                }
            }
        }

        // Whether two bodies, each of a part as the part has it and placed, are proven to share a point of both their insides.
        @OptIn(ExperimentalAtomicApi::class)
        private fun surely(one: Pair<PartId, Pair<Body, Body>>, other: Pair<PartId, Pair<Body, Body>>): Boolean {
            val first = prepared(one.first).meshes.getValue(one.second.first).get() ?: return false
            val second = prepared(other.first).meshes.getValue(other.second.first).get() ?: return false
            val inBoth = { point: Vec3 -> insideBoth(point, one.second.second, other.second.second) }
            return (
                MeshOverlap.provenDeep(first, second, meshTolerance, inBoth) ||
                    MeshOverlap.provenDeep(second, first, meshTolerance, inBoth)
                ).also { if (it) surelySoFar.incrementAndFetch() }
        }

        private fun insideBoth(point: Vec3, one: Body, other: Body): Boolean =
            one.provenInside(point, Tolerance.DEFAULT) && other.provenInside(point, Tolerance.DEFAULT)

        @OptIn(ExperimentalAtomicApi::class)
        private val surelySoFar = AtomicInt(0)

        /** How many pairs of bodies their meshes showed surely overlap, never intersected for that: work, counted. */
        @OptIn(ExperimentalAtomicApi::class)
        val surely: Int get() = surelySoFar.load()

        /**
         * How much work asking [pair] is likely to take ([dittocad.kernel.boolean.likelyWork]), read from its parts' own
         * bodies' kept face trees before any body is placed or intersected: an order to ask pairs in, never an answer.
         * Only the bodies whose boxes meet are read, and only the pairs of their faces whose boxes meet.
         */
        fun likelyWork(pair: Pair<PartId, PartId>): Long {
            val (a, b) = pair
            val (atA, atB) = (placements[a] ?: Transform.IDENTITY) to (placements[b] ?: Transform.IDENTITY)
            val others = boxes.volumesOf(b)
            return boxes.volumesOf(a).sumOf { one ->
                val box = placedBox(one.placedBounds(), atA)
                others.filter { placedBox(it.placedBounds(), atB).overlaps(box) }.sumOf { other ->
                    // Each read through the solid it was moved from, which every placement of it shares: none moved for it.
                    likelyWork(one.solidRead(), atA after one.movedBy(), other.solidRead(), atB after other.movedBy())
                }
            }
        }

        /** Where the two parts of [pair] take up the same space thicker than the threshold; null where they do not. */
        fun collisionOf(pair: Pair<PartId, PartId>): Collision? = (asked(pair) as? CollisionAnswer.Compared)?.collision

        /**
         * Whether the two parts of [pair] take up the same space by more than [least] cubic millimetres, for as long as
         * [going] says the answer is wanted, asked through the kernel's work: a pair dropped on the way, or one the
         * kernel cannot intersect, is said to be so, never taken for parts that are clear of each other. Asked of
         * the [worker]-th of those made ([workers]), which no other pair asked at the same time is asked of. The
         * traces of each intersection are shared out among [split]'s pieces ([Booleans.intersect]), which only that worker's
         * pairs are given.
         */
        @OptIn(ExperimentalAtomicApi::class)
        fun asked(
            pair: Pair<PartId, PartId>,
            worker: Int = 0,
            split: Tasks = Tasks.ONE_BY_ONE,
            settling: Boolean = false,
            going: () -> Boolean = { true },
        ): CollisionAnswer = workers[worker].let { by ->
            by.holdingOnly(pair)
            if (settling && surelyOverlapping(pair, by)) CollisionAnswer.Overlapping else compared(pair, by, split, going)
        }

        /** Whether the two parts of [pair] take up the same space, and how much, as [asked] works it out to its end. */
        @OptIn(ExperimentalAtomicApi::class)
        private fun compared(pair: Pair<PartId, PartId>, by: Worker, split: Tasks, going: () -> Boolean): CollisionAnswer {
            val (a, b) = pair
            val overlap = by.placedOf(a).flatMap { (ownOne, one) ->
                by.placedOf(b).filter { (ownOther, other) ->
                    boxOf(b, ownOther, other).overlaps(boxOf(a, ownOne, one)) && mayMeet(a, ownOne, b, ownOther, by.room)
                }.mapNotNull { (ownOther, other) ->
                    exactSoFar.incrementAndFetch()
                    val near = facesNear(a to ownOne, one, b to ownOther, other, by.room)
                    when (
                        val met =
                            Booleans.intersect(one, other, split = split, near = near, going = going) ?: return CollisionAnswer.Dropped
                    ) {
                        is Outcome.Done -> met.value.lessTouching(one, other).takeIf { !it.isEmpty }
                        is Outcome.Failed -> return CollisionAnswer.Refused(met.failure)
                    }
                }
            }
            // What is in both is an overlap however thin (owner), but for what lies within the accuracy the file holds the
            // two to, which is where they touch (decisions, 2026-11-26).
            // A screw's thread in its tapped hole, the band between the screw at its nominal size and the hole at the
            // thread's minor size, is no collision (regression case 572).
            val pieces = overlap.map { it to MassProperties.of(it) }.filter { (_, mass) -> mass.volume > 0.0 }
            val threads = ArrayList<Body>()
            // A piece that is a thread engaged and nothing more is no collision; one about a thread and more is what is left of
            // it without the band the thread engages in, if anything.
            val colliding = pieces.mapNotNull { (piece, mass) ->
                if (Threads.engaged(piece, mass)) return@mapNotNull null.also { threads += piece }
                val rest = Threads.withoutThread(piece) ?: return@mapNotNull piece to mass
                threads += piece
                rest.takeIf { !it.isEmpty }?.let { it to MassProperties.of(it) }?.takeIf { (_, left) -> left.volume > 0.0 }
            }
            // Thicker than the threshold, compared exactly with the threshold as written: a warning; else counted apart.
            val (above, below) = colliding.partition { (_, mass) -> Real.of(thickness(mass)).compare(threshold) == Order.Greater }
            // Kept on copies of their surfaces with nothing found on them: an answer is kept as long as its two parts stand
            // unchanged, and on the searched surfaces it held all that the search found there, every pair's, for good.
            return CollisionAnswer.Compared(collisionOf(a, b, above), threads.map(Body::unsearched), collisionOf(a, b, below))
        }

        /**
         * Which faces of [one] and [other], placed bodies of the two parts each as its part has it, come near enough each
         * other for their intersection to meet them, as the two meshes show: each mesh lies within its tolerance of its
         * solid, so two faces that come within the reach asked ([Booleans.reachOf]) have triangles within that and both
         * tolerances of each other. Null where either has no mesh, or the meshes' tolerance is not known.
         */
        @OptIn(ExperimentalAtomicApi::class)
        private fun facesNear(
            one: Pair<PartId, Body>,
            placedOne: Body,
            other: Pair<PartId, Body>,
            placedOther: Body,
            room: MeshOverlap.Room,
        ): FacesNear? {
            if (meshTolerance <= 0.0) return null
            val first = prepared(one.first).meshes.getValue(one.second).get() ?: return null
            val second = prepared(other.first).meshes.getValue(other.second).get() ?: return null
            val reach = Booleans.reachOf(placedOne, placedOther)
            val (ofOne, ofOther) = first.triangles to second.triangles
            val pairs = MeshOverlap.facesNear(first, second, near + reach, room).mapTo(LinkedHashSet()) { pair ->
                ofOne.names[(pair ushr Int.SIZE_BITS).toInt()] to ofOther.names[pair.toInt()]
            }
            return FacesNear(reach, pairs, seen(ofOne, one.second), seen(ofOther, other.second))
        }

        // The names of the faces of [body] its mesh's [triangles] show: those whose every face of the body has triangles there.
        private fun seen(triangles: MeshOverlap.Triangles, body: Body): Set<FaceName> {
            val unshown = body.faces.filter { it !in triangles.shown }.mapTo(LinkedHashSet()) { it.name }
            return body.faces.mapTo(LinkedHashSet()) { it.name } - unshown
        }

        private fun collisionOf(a: PartId, b: PartId, pieces: List<Pair<Body, MassProperties>>): Collision? = pieces.takeIf {
            it.isNotEmpty()
        }?.let {
            Collision(
                a,
                b,
                it.sumOf { (_, mass) -> mass.volume },
                it.map { (piece, _) -> piece.unsearched() },
                it.maxOf { (_, mass) -> thickness(mass) },
            )
        }
    }

    /** A body with no mesh, placed: its pairs are intersected exactly. */
    private val NO_MESH = Any()

    /** How thick a piece is on average: its volume over half its area, a slab's own thickness. */
    private fun thickness(mass: MassProperties): Double = if (mass.area > 0.0) 2 * mass.volume / mass.area else 0.0
}

// One slot per hash encountered in this search, branching on successive bits up to the width of the hash.
@OptIn(ExperimentalAtomicApi::class)
private class SearchSlots<T> {
    private class Slot<T>(val hash: Int) {
        val entries = AtomicReference<List<T>>(emptyList())
        val low = AtomicReference<Slot<T>?>(null)
        val high = AtomicReference<Slot<T>?>(null)
    }

    private val first = AtomicReference<Slot<T>?>(null)

    operator fun get(key: Any): AtomicReference<List<T>> = checkNotNull(slot(key.hashCode(), create = true)).entries

    fun existing(key: Any): List<T> = slot(key.hashCode(), create = false)?.entries?.load().orEmpty()

    private fun slot(hash: Int, create: Boolean): Slot<T>? {
        var next = first
        var bits = hash
        while (true) {
            val found = next.load() ?: if (create) next.install(hash) else return null
            if (found.hash == hash) return found
            next = if (bits and 1 == 0) found.low else found.high
            bits = bits ushr 1
        }
    }

    private fun AtomicReference<Slot<T>?>.install(hash: Int): Slot<T> {
        compareAndSet(null, Slot(hash))
        return checkNotNull(load())
    }
}

// One slot per key asked for in this search, found by its hash's successive bits and then by the key itself: keys of one
// hash, once its bits are spent, follow one another along the low branches. A slot's value is made by whoever installs
// it, once, and found again by every thread that asks for the same key.
@OptIn(ExperimentalAtomicApi::class)
private class KeyedSlots<K : Any, V : Any>(private val make: (K) -> V) {
    private class Slot<K, V>(val key: K, val hash: Int, val value: V) {
        val low = AtomicReference<Slot<K, V>?>(null)
        val high = AtomicReference<Slot<K, V>?>(null)
    }

    private val first = AtomicReference<Slot<K, V>?>(null)

    /** The value of [key], made the first time any thread asks for it. */
    fun of(key: K): V = checkNotNull(slot(key, create = true)).value

    /** The value of [key] where one was made, else null. */
    fun existing(key: K): V? = slot(key, create = false)?.value

    private fun slot(key: K, create: Boolean): Slot<K, V>? {
        val hash = key.hashCode()
        var next = first
        var bits = hash
        while (true) {
            val found = next.load() ?: if (create) next.install(key, hash) else return null
            if (found.hash == hash && found.key == key) return found
            next = if (bits and 1 == 0) found.low else found.high
            bits = bits ushr 1
        }
    }

    private fun AtomicReference<Slot<K, V>?>.install(key: K, hash: Int): Slot<K, V> {
        compareAndSet(null, Slot(key, hash, make(key)))
        return checkNotNull(load())
    }
}

/** Each mesh's triangles shared by the workers until the last placed mesh reading them is let go. */
@OptIn(ExperimentalAtomicApi::class)
internal class SharedTriangles(slots: Int) {
    /** One mesh's triangles, made by whoever reads them first, and how many placed meshes read them now. */
    inner class Held(val mesh: BodyMesh) {
        val triangles: MeshOverlap.Triangles by lazy { MeshOverlap.Triangles(mesh).also { built.incrementAndFetch() } }
        val users = AtomicInt(1)
    }

    private val capacity = maxOf(1, slots)
    private val lists = SearchSlots<Held>()

    private fun listOf(mesh: BodyMesh) = lists[(mesh.hashCode() and Int.MAX_VALUE) % capacity]

    private val built = AtomicInt(0)
    private val active = AtomicInt(0)

    /** How many meshes' triangles were made so far: one a mesh while any part placing it is held (work counted). */
    val made: Int get() = built.load()

    /** How many meshes' triangles are held now. */
    val held: Int get() = active.load()

    /** The triangles of [mesh], read by one more placed mesh: the same as every other part's placing it reads now. */
    fun of(mesh: BodyMesh): Held {
        val list = listOf(mesh)
        while (true) {
            val now = list.load()
            val found = now.firstOrNull { it.mesh === mesh }
            if (found != null) {
                // Once the last reader releases a mesh, another reader can help remove it but cannot reclaim it.
                val users = found.users.load()
                if (users == 0) {
                    forget(found)
                } else if (found.users.compareAndSet(users, users + 1)) {
                    return found
                }
                continue
            }
            val made = Held(mesh)
            if (list.compareAndSet(now, now + made)) {
                active.incrementAndFetch()
                return made
            }
        }
    }

    /** One placed mesh no longer reads [held]: let go once none does. */
    fun release(held: Held) {
        if (held.users.decrementAndFetch() == 0) forget(held)
    }

    private fun forget(held: Held) {
        val list = listOf(held.mesh)
        while (true) {
            val now = list.load()
            if (now.none { it === held }) return
            if (list.compareAndSet(now, now.filterNot { it === held })) {
                active.decrementAndFetch()
                return
            }
        }
    }
}
