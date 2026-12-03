package dittocad.model

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.placedSince
import dittocad.model.evaluation.Dragging
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joined
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.Volume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A drag step solves the dragged part's piece alone (PERF-60): the parts its joints reach, every other part standing
 * fast. Its placements are those solving every joint gives, step after step; and what a step reads and relates is the
 * same among 10 parts as among 1,000.
 */
class DraggingTest {
    private val plate: Part = Part(PartId("plate"), "plate")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("5 mm"),
                "-20 mm",
                origin = listOf("20 mm", "20 mm", "15 mm"),
                operation = Operation.Cut(),
            ),
        ).first
    private val pin: Part = Part(PartId("pin"), "pin")
        .adding("pin", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm"))).first

    private val plateBodies = Evaluator().evaluate(plate).bodies.values
    private val pinBodies = Evaluator().evaluate(pin).bodies.values

    /** How many times a part's bodies were asked for. */
    private var bodiesRead = 0

    private val bodies = { part: PartId ->
        bodiesRead++
        if (part.value.startsWith("A")) plateBodies else pinBodies
    }

    private fun round(volumes: Collection<Volume>) = volumes.flatMap { it.solid.faces }.first { it.surface is Cylinder }.name.value

    private fun plateOf(pair: Int) = PartId("A$pair")

    private fun pinOf(pair: Int) = PartId("B$pair")

    /**
     * [pairs] plates, 100 mm apart along X, each with its pin standing in its hole, held there by [held] as each pair's
     * index says: concentric, or fixed, or a hinge, or with slide stops too; the pins of those [displaced] stand off
     * their holes' axes, so their joints cannot hold where they stand.
     */
    private fun document(
        pairs: Int,
        held: (Int) -> List<JointKind> = { listOf(JointKind.CONCENTRIC) },
        displaced: Set<Int> = emptySet(),
    ): Document {
        val parts = (0 until pairs).flatMap {
            listOf(plate.copy(id = plateOf(it), name = "plate $it"), pin.copy(id = pinOf(it), name = "pin $it"))
        }
        val joints = (0 until pairs).flatMap { pair ->
            val hole = PartFace(plateOf(pair), FaceReference(round(plateBodies)))
            val side = PartFace(pinOf(pair), FaceReference(round(pinBodies)))
            held(pair).map { kind ->
                when (kind) {
                    JointKind.SLIDE_STOPS ->
                        Joint(
                            "Travel $pair",
                            PartFace(plateOf(pair), FaceReference("F1.top")),
                            PartFace(pinOf(pair), FaceReference("F1.bottom")),
                            kind,
                            "-20 mm",
                            "5 mm",
                        )
                    JointKind.HINGE -> Joint("Hinge $pair", hole, side, kind, "0 deg", "90 deg")
                    else -> Joint("Joint $pair", hole, side, kind)
                }
            }
        }
        val places = (0 until pairs).flatMap { pair ->
            val off = if (pair in displaced) 3.0 else 0.0
            listOf(
                plateOf(pair) to Transform.translation(Vec3(100.0 * pair, 0.0, 0.0)),
                pinOf(pair) to Transform.translation(Vec3(100.0 * pair - 80.0 + off, -30.0, 5.0)),
            )
        }.toMap()
        return Joining.placing(Document(parts = parts, joints = joints), places)
    }

    /**
     * Drags [part] of [start] by [grabbed] through [targets], one [Dragging] for the drag, each step's placements checked
     * against solving every joint, then taken; the document it leaves.
     */
    private fun dragsAsTheWholeSolve(start: Document, part: PartId, grabbed: Vec3, targets: List<Vec3>): Document {
        val dragging = Dragging(start, bodies, emptyMap(), part)
        var now = start
        for (target in targets) {
            val pull = Pull(part, grabbed, target)
            val whole = WholeDragging.dragged(now, bodies, emptyMap(), pull)
            val piece = dragging.step(now, pull)
            assertEquals(whole, piece?.let { now.placedAs(it) }, "the same placements as the whole solve, toward $target")
            if (piece != null) now = Joining.placing(now, piece)
        }
        return now
    }

    private fun path(from: Vec3, vararg by: Vec3) = by.runningFold(from) { at, step -> at + step }.drop(1)

    @Test
    fun aPinDraggedAmongOtherJointsIsPlacedAsSolvingEveryJointPlacesIt() {
        val kinds = listOf(
            listOf(JointKind.CONCENTRIC, JointKind.SLIDE_STOPS),
            listOf(JointKind.CONCENTRIC),
            listOf(JointKind.FIXED),
            listOf(JointKind.HINGE),
            listOf(JointKind.CONCENTRIC, JointKind.SLIDE_STOPS),
        )
        val start = document(kinds.size, { kinds[it] })
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val from = Joining.placementOf(start, pinOf(0)).point(grabbed)
        val end = dragsAsTheWholeSolve(
            start,
            pinOf(0),
            grabbed,
            path(from, Vec3(5.0, 0.0, 4.0), Vec3(0.0, 3.0, 40.0), Vec3(-2.0, 1.0, -70.0), Vec3(0.0, 0.0, 10.0)),
        )
        assertTrue(Joining.placementOf(end, pinOf(0)) != Joining.placementOf(start, pinOf(0)), "the pin moved")
        (1 until kinds.size).forEach { pair ->
            assertEquals(Joining.placementOf(start, pinOf(pair)), Joining.placementOf(end, pinOf(pair)), "pin $pair stayed")
        }
    }

    @Test
    fun aPlateAndAFreePartDraggedArePlacedAsSolvingEveryJointPlacesThem() {
        val start = document(4, { if (it == 2) listOf(JointKind.FIXED) else listOf(JointKind.CONCENTRIC) })
        val lift = path(Vec3(100.0, 0.0, 10.0), Vec3(0.0, 0.0, 6.0), Vec3(3.0, 0.0, 6.0))
        dragsAsTheWholeSolve(start, plateOf(1), Vec3(0.0, 0.0, 10.0), lift)
        dragsAsTheWholeSolve(start, plateOf(2), Vec3(0.0, 0.0, 10.0), path(Vec3(200.0, 0.0, 10.0), Vec3(7.0, 2.0, 0.0)))
        val free = Joining.placing(
            start.copy(parts = start.parts + pin.copy(id = PartId("Bfree"))),
            mapOf(PartId("Bfree") to Transform.translation(Vec3(0.0, 500.0, 0.0))),
        )
        dragsAsTheWholeSolve(free, PartId("Bfree"), Vec3.ZERO, path(Vec3(0.0, 500.0, 0.0), Vec3(4.0, 4.0, 4.0), Vec3(-1.0, 0.0, 0.0)))
    }

    @Test
    fun aJointElsewhereThatCannotHoldStopsTheDragAsSolvingEveryJointDoes() {
        val start = document(3, displaced = setOf(2))
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val from = Joining.placementOf(start, pinOf(0)).point(grabbed)
        val whole = WholeDragging.dragged(start, bodies, emptyMap(), Pull(pinOf(0), grabbed, from + Vec3(0.0, 0.0, 5.0)))
        assertNull(whole, "the whole solve stops")
        dragsAsTheWholeSolve(start, pinOf(0), grabbed, path(from, Vec3(0.0, 0.0, 5.0)))
        // A part no joint holds goes where it is dragged all the same.
        val free = Joining.placing(start.copy(parts = start.parts + pin.copy(id = PartId("Bfree"))), emptyMap())
        dragsAsTheWholeSolve(free, PartId("Bfree"), Vec3.ZERO, path(Vec3.ZERO, Vec3(4.0, 0.0, 0.0)))
    }

    @Test
    fun whetherTheJointsElsewhereHoldIsKeptFromDragToDragAndAskedAgainOnlyWhereAPartChanged() {
        val pairs = 5
        var document = document(pairs, displaced = setOf(2))
        // What the parts are made as: an object for each part, a part made anew a new one.
        var made: dittocad.model.evaluation.EditedMap<PartId, Any> = dittocad.model.evaluation.EditedMap.of(
            document.parts.associate {
                it.id to
                    Any()
            },
        )
        val grabbed = Vec3(100.0, 50.0, 30.0)
        var kept: dittocad.model.evaluation.HeldPieces? = null
        // Each drag: the pair whose pin is dragged, and the pairs whose pins stand off their holes as it begins.
        val drags = listOf(0 to setOf(2), 1 to setOf(2), 0 to emptySet(), 3 to setOf(4), 3 to setOf(1, 4), 2 to emptySet())
        var wasOff = setOf(2)
        for ((index, drag) in drags.withIndex()) {
            val (pair, off) = drag
            // The pins put on their holes' axes, or off them, where this drag needs them otherwise than the last.
            val moved = (off - wasOff) + (wasOff - off)
            document = Joining.placing(
                document,
                moved.associate { pinOf(it) to Transform.translation(Vec3(100.0 * it - 80.0 + if (it in off) 3.0 else 0.0, -30.0, 5.0)) },
            )
            wasOff = off
            if (index == 3) made = made.edited(mapOf(plateOf(4) to Any()))
            val pull = Pull(pinOf(pair), grabbed, Joining.placementOf(document, pinOf(pair)).point(grabbed) + Vec3(0.0, 0.0, 5.0))
            val dragging = Dragging(document, bodies, emptyMap(), pinOf(pair), madeFrom = made, before = kept)
            val step = dragging.step(document, pull)
            assertEquals(Dragging(document, bodies, emptyMap(), pinOf(pair)).step(document, pull), step, "drag $index as from nothing")
            assertEquals(
                WholeDragging.dragged(document, bodies, emptyMap(), pull),
                step?.let {
                    document.placedAs(it)
                },
                "drag $index as the whole solve",
            )
            val held = assertNotNull(dragging.heldPieces, "drag $index asked whether the joints elsewhere hold")
            if (kept != null) assertTrue(held.piecesAsked < pairs, "drag $index asked ${held.piecesAsked} of $pairs pieces")
            kept = held
        }
    }

    /** [one] and [other] the same: every part placed alike to within what the kernel's numbers hold, all else exactly. */
    private fun assertSame(one: Joined, other: Joined, what: String) {
        assertEquals(one.placements.keys, other.placements.keys, "$what: the same parts placed")
        one.placements.forEach { (part, at) ->
            val there = other.placements.getValue(part)
            listOf(Vec3.ZERO, Vec3.X, Vec3.Y, Vec3.Z).forEach { point ->
                assertTrue(at.point(point).distanceTo(there.point(point)) <= PLACED, "$what: $part placed alike")
            }
        }
        assertEquals(one.problems, other.problems, "$what: the same problems")
        assertEquals(one.freedom, other.freedom, "$what: the same freedom")
        assertEquals(one.motions, other.motions, "$what: the same motions")
        assertEquals(one.redundant, other.redundant, "$what: the same redundant joints")
    }

    @Test
    fun theJointsPlacedPieceByPieceAndAgainWhereAPartMovedAreThoseSolvingEveryJointAtOnceGives() {
        val kinds = listOf(
            listOf(JointKind.CONCENTRIC, JointKind.SLIDE_STOPS),
            listOf(JointKind.CONCENTRIC),
            listOf(JointKind.FIXED),
            listOf(JointKind.HINGE),
            listOf(JointKind.CONCENTRIC, JointKind.PARALLEL),
        )
        // The second pair's pin off its hole's axis: placing the joints takes it there.
        val start = document(kinds.size, { kinds[it] }, displaced = setOf(1))
        val placed = Joining.placed(start, bodies, emptyMap())
        assertNotNull(placed.pieces, "placed piece by piece")
        assertSame(wholePlaced(start, bodies), placed, "placed")
        assertTrue(placed.placements.getValue(pinOf(1)) != Joining.placementOf(start, pinOf(1)), "the pin off its axis was placed")
        var now = Joining.placing(start, placed.placements)
        var joined = Joining.placed(now, bodies, emptyMap())
        for ((step, part) in listOf(pinOf(0), plateOf(3), pinOf(4), PartId("A2")).withIndex()) {
            val next = Joining.placing(
                now,
                mapOf(part to (Transform.translation(Vec3(0.0, 1.0 + step, 2.0)) after Joining.placementOf(now, part))),
            )
            val moved = assertNotNull(next.placedSince(now), "the parts placed elsewhere known")
            val again = assertNotNull(Joining.placedAgain(next, bodies, emptyMap(), joined, moved), "placed again")
            assertSame(wholePlaced(next, bodies), again, "placed again after $part moved")
            now = next
            joined = again
        }
    }

    @Test
    fun theJointsPlacedAgainWhereAPartWasTakenAwayAreThoseSolvingEveryJointAtOnceGives() {
        val kinds = listOf(
            listOf(JointKind.CONCENTRIC),
            listOf(JointKind.CONCENTRIC, JointKind.SLIDE_STOPS),
            listOf(JointKind.HINGE),
            listOf(JointKind.FIXED),
        )
        // The last pair's pin off its hole's axis, so its piece's placing differs from where it is written.
        var now = document(kinds.size, { kinds[it] }, displaced = setOf(kinds.size - 1))
        var joined = Joining.placed(now, bodies, emptyMap())
        // A pin, the plate held fast for the others, a pin left joined to none, and the last joined part.
        for (part in listOf(pinOf(2), plateOf(0), pinOf(1), plateOf(3))) {
            val next = now.removingPart(part)
            val again = assertNotNull(Joining.placedWithout(next, bodies, emptyMap(), joined, setOf(part)), "placed without $part")
            assertSame(wholePlaced(next, bodies), again, "placed again after $part was taken away")
            assertEquals(Joining.placed(next, bodies, emptyMap()).placements.keys, again.placements.keys, "the parts placed without $part")
            now = next
            joined = again
        }
    }

    @Test
    fun aPartTakenAwayGoesOverTheJointsOfItsPieceAloneAmongFewPairsAndMany() {
        // A pin taken away: its joint goes, every other pair's piece kept as it was numbered, none gone over.
        val goneOver = { pairs: Int ->
            val start = document(pairs)
            val joined = Joining.placed(start, bodies, emptyMap())
            val next = start.removingPart(pinOf(2))
            val again = assertNotNull(Joining.placedWithout(next, bodies, emptyMap(), joined, setOf(pinOf(2))), "placed without the pin")
            assertSame(wholePlaced(next, bodies), again, "placed again without the pin among $pairs pairs")
            again.jointsGoneOver to again.partsPlaced
        }
        assertEquals(goneOver(FEW_PAIRS), goneOver(MANY_PAIRS), "joints gone over among $FEW_PAIRS pairs and among $MANY_PAIRS")
    }

    /** What each of [steps] steps of a drag of the first pin costs among [pairs] pairs: joints related and parts' bodies read. */
    private fun stepCost(pairs: Int, steps: Int): Pair<Long, Int> {
        val start = document(pairs, {
            if (it % 2 == 0) listOf(JointKind.CONCENTRIC, JointKind.SLIDE_STOPS) else listOf(JointKind.CONCENTRIC)
        })
        val dragging = Dragging(start, bodies, emptyMap(), pinOf(0))
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val from = Joining.placementOf(start, pinOf(0)).point(grabbed)
        var now = start
        // The first step asks, once for the drag, whether the joints elsewhere hold.
        now = Joining.placing(now, assertNotNull(dragging.step(now, Pull(pinOf(0), grabbed, from + Vec3(0.0, 0.0, 1.0)))))
        val related = dragging.jointsRelated
        bodiesRead = 0
        repeat(steps) { step ->
            val pull = Pull(pinOf(0), grabbed, from + Vec3(0.5 * step, 0.0, 2.0 + step))
            now = Joining.placing(now, assertNotNull(dragging.step(now, pull)))
        }
        return (dragging.jointsRelated - related) to bodiesRead
    }

    @Test
    fun aDragStepRelatesAndReadsAsMuchAmongAThousandPartsAsAmongTen() {
        val steps = 5
        val few = stepCost(5, steps)
        val many = stepCost(500, steps)
        assertEquals(few, many, "joints related and bodies read over $steps steps: among 10 parts $few, among 1,000 $many")
        // The pin's two joints each step, each reading its two parts' faces once for each face it names.
        assertEquals(2L * steps, many.first)
    }

    private companion object {
        // Placements alike to well within the kernel's own precision.
        const val PLACED = 1e-12
        const val FEW_PAIRS = 10
        const val MANY_PAIRS = 100
    }
}
