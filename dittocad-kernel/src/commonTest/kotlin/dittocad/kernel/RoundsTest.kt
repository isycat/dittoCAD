package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.facesReadAsRound
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.keptOrCarried
import dittocad.kernel.topology.over
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How far a file's vertices lie off its edges' ends here, in millimetres. */
private const val LOOSE = 3e-4

/**
 * Fillets found on any body, a file's as well as ours, and edited as fillets (report 379's class): taken off to the sharp
 * edge they rounded, put back at another radius, and kept as they were round a face that changes under them.
 */
class RoundsTest {
    private val hole = FaceName("hole.side0")
    private val top = FaceName("plate.top")

    /** A 60 by 40 by 10 plate drilled through at its middle with a hole of [radius]. */
    private fun drilled(radius: Double = 6.0): Body = Booleans.subtract(
        box(60.0, 40.0, 10.0, name = "plate"),
        cylinder(radius, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, -10.0)), "hole"),
    ).orThrow()

    /** [plate] with its hole's rim on the top rounded at [radius]. */
    private fun rimmed(plate: Body, radius: Double): Body =
        Blends.fillet(plate, Blends.edgesBetween(plate, hole, top), radius, "rim").orThrow()

    /** The 60 by 40 by 10 plate with its top's long front edge rounded at [radius]. */
    private fun edged(radius: Double): Body {
        val plate = box(60.0, 40.0, 10.0, name = "plate")
        val front = plate.faces.first { it.surface is Plane && it.bounds.max.y < 1e-9 }.name
        return Blends.fillet(plate, Blends.edgesBetween(plate, front, top), radius, "edge").orThrow()
    }

    private fun roundFace(body: Body) = body.faces.single { it.name.value.startsWith("rim") || it.name.value.startsWith("edge") }.name

    /**
     * A fillet read on a body is not read again on one a face move made of it that leaves its faces and those beside them
     * as they were: each step of a drag on a large imported part read every fillet row's rounds anew (the RC buggy's
     * chassis, 2026-11-30). One the move reaches is read anew.
     */
    @Test
    fun aFilletAMoveDoesNotReachIsNotReadAgain() {
        // A pocket's rim rounded: the plate's bottom moved down reaches its sides, never the pocket, its rim or the top.
        val pocketed = Booleans.subtract(
            box(60.0, 40.0, 10.0, name = "plate"),
            cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 5.0)), "hole"),
        ).orThrow()
        val body = rimmed(pocketed, 2.0)
        val round = roundFace(body)
        val read = Rounds.roundOf(body, round)
        val bottom = body.faces.first { it.surface is Plane && it.bounds.max.z < 1e-9 }.name
        val longer = Shells.moveFace(body, bottom, 5.0).orThrow()
        val before = RoundWork.roundsIn
        val rechecked = RoundWork.edgesRechecked
        val again = Rounds.roundOf(longer, round)
        assertEquals(before, RoundWork.roundsIn, "the rim read as before")
        assertEquals(rechecked, RoundWork.edgesRechecked, "known to stand from what the move made anew alone")
        assertEquals(read?.radius, again?.radius)
        assertEquals(read?.sides, again?.sides)
        val deeper = Shells.moveFace(body, top, 2.0).orThrow()
        Rounds.roundOf(deeper, round)
        assertTrue(RoundWork.roundsIn > before, "the rim read anew beside a top that moved")
    }

    @Test
    fun anAnswerReadFromFacesAMoveKeepsIsCarriedToTheBodyItMakes() {
        val pocketed = Booleans.subtract(
            box(60.0, 40.0, 10.0, name = "plate"),
            cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 5.0)), "hole"),
        ).orThrow()
        val body = rimmed(pocketed, 2.0)
        val rim = checkNotNull(body.faceCalled(roundFace(body)))
        val read = { on: Body ->
            on.keptOrCarried("rim") { rim.name.value to facesReadAsRound(rim).ifEmpty { body.facesBeside(rim) + rim } }
        }
        Rounds.roundOf(body, rim.name)
        assertEquals(rim.name.value, read(body))
        val bottom = body.faces.first { it.surface is Plane && it.bounds.max.z < 1e-9 }.name
        val longer = Shells.moveFace(body, bottom, 5.0).orThrow()
        assertEquals(rim.name.value, longer.keptOrCarried<String>("rim") { error("read again on a body that kept its faces") })
        val deeper = Shells.moveFace(body, top, 2.0).orThrow()
        var again = false
        deeper.keptOrCarried("rim") { "again".also { again = true } to emptySet<Face>() }
        assertTrue(again, "read again beside a top that moved")
    }

    @Test
    fun aHolesRimFilletIsFoundAndTheHoleIsNot() {
        val body = rimmed(drilled(), 2.0)
        val rounds = Rounds.of(body)
        assertEquals(listOf(roundFace(body)), rounds.map { it.face }, "the rim's round alone")
        assertEquals(setOf(setOf(hole), setOf(top)), rounds.single().sides.toList().toSet())
        assertNear(2.0, rounds.single().radius)
        assertNull(Rounds.roundOf(body, hole), "the hole's wall rounds nothing")
    }

    @Test
    fun aRimFilletTakenOffLeavesTheSharpRimAndEveryOtherFaceAsItWas() {
        val body = rimmed(drilled(), 2.0)
        val sharp = Rounds.remove(body, setOf(roundFace(body))).orThrow()
        assertNear(checkedProperties(drilled()).volume, checkedProperties(sharp).volume, 1e-9, "the plate as drilled")
        assertEquals(drilled().faces.map { it.name }.toSet(), sharp.faces.map { it.name }.toSet(), "the faces it had, named as they were")
    }

    @Test
    fun aRimFilletPutBackAtAnotherRadiusIsTheFilletOfThatRadiusUnderItsName() {
        val body = rimmed(drilled(), 2.0)
        val round = roundFace(body)
        val wider = Rounds.resize(body, setOf(round), 3.0).orThrow()
        assertNear(checkedProperties(rimmed(drilled(), 3.0)).volume, checkedProperties(wider).volume, 1e-9, "as rounded at 3")
        assertNear(3.0, Rounds.roundOf(wider, round)!!.radius, what = "the round keeps its name")
    }

    @Test
    fun aStraightEdgesFilletIsFoundTakenOffAndPutBackAtAnotherRadius() {
        val body = edged(4.0)
        val round = Rounds.of(body).single()
        assertNear(4.0, round.radius)
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Rounds.remove(body, setOf(round.face)).orThrow()).volume, 1e-9, "the box")
        assertNear(
            checkedProperties(edged(1.5)).volume,
            checkedProperties(Rounds.resize(body, setOf(round.face), 1.5).orThrow()).volume,
            1e-9,
        )
    }

    /**
     * A fillet dragged is a fillet of another radius, its middle where the drag takes it: an outside edge's round pulled
     * out 1 comes nearer the sharp edge, a middle (sqrt 2 - 1) r from it, so smaller by 1 / (sqrt 2 - 1).
     */
    @Test
    fun aFilletsFaceMovedIsTheFilletWhoseMiddleLiesWhereTheMoveTakesIt() {
        val body = edged(4.0)
        val round = Rounds.of(body).single()
        val smaller = 4.0 - 1.0 / (sqrt(2.0) - 1.0)
        assertNear(smaller, round.radiusMovedBy(1.0), what = "pulled out")
        assertNear(
            checkedProperties(edged(smaller)).volume,
            checkedProperties(Shells.moveFace(body, round.face, 1.0).orThrow()).volume,
            1e-9,
        )
        assertNear(
            checkedProperties(edged(5.0)).volume,
            checkedProperties(Shells.moveFace(body, round.face, -(sqrt(2.0) - 1.0)).orThrow()).volume,
            1e-9,
        )
    }

    /** A hole widened under the fillet round its rim: the fillet comes off, the hole widens, the fillet goes back round it. */
    @Test
    fun aHoleWidenedUnderItsRimFilletKeepsTheFillet() {
        val body = rimmed(drilled(6.0), 2.0)
        // A hole's wall faces its axis: moved in, back into the plate, the hole widens.
        val widened = Shells.moveFace(body, hole, -1.0).orThrow()
        assertNear(checkedProperties(rimmed(drilled(7.0), 2.0)).volume, checkedProperties(widened).volume, 1e-9, "the 7 mm hole, rimmed")
        assertEquals(body.faces.map { it.name }.toSet(), widened.faces.map { it.name }.toSet(), "every face named as it was")
    }

    /** [body] with its bottom a little off the edges round it, as a file's faces are: no nearer than the file was written. */
    private fun asAFileHasIt(body: Body): Body = Body(
        body.faces.map { face ->
            val plane = (face.surface as? Plane)?.takeIf { face.name.value == "plate.bottom" } ?: return@map face
            Face(Plane(plane.frame.copy(origin = plane.frame.origin - Vec3.Z * LOOSE)), face.forward, face.loops, face.name, face.origins)
        },
    )

    /** A file's solid is held to the file's own accuracy when a fillet goes back round a face changed under it (report 379). */
    @Test
    fun aHoleWidenedUnderItsRimFilletOnASolidAsLooseAsAFileKeepsTheFillet() {
        val body = asAFileHasIt(rimmed(drilled(6.0), 2.0))
        assertTrue(body.fit > LOOSE / 2, "the solid is as loose as a file: ${body.fit}")
        val widened = Rounds.around(body, setOf(hole)) { sharp -> Shells.moveFace(sharp, hole, -1.0) }.orThrow()
        assertNear(checkedProperties(rimmed(drilled(7.0), 2.0)).volume, MassProperties.of(widened).volume, 1e-2, "the 7 mm hole, rimmed")
        assertEquals(emptyList(), BodyCheck.findings(widened, Tolerance.DEFAULT.over(body)))
    }

    /** [edged]'s plate drilled upright at (30, 2) with a hole of [radius]. */
    private fun crossed(radius: Double) =
        Booleans.subtract(edged(4.0), cylinder(radius, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 2.0, -10.0)), "hole")).orThrow()

    /** A hole through a fillet and the face below it parts the fillet in two: both off, the hole runs up to the sharp edge. */
    @Test
    fun aFilletAHoleCutsInTwoComesOffWithTheHoleRunningUpToTheSharpEdge() {
        val body = crossed(3.0)
        val pieces = Rounds.of(body).map { it.face }.toSet()
        assertEquals(2, pieces.size, "the fillet's two pieces")
        val drilledBox = Booleans.subtract(
            box(60.0, 40.0, 10.0, name = "plate"),
            cylinder(3.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 2.0, -10.0)), "hole"),
        )
        assertNear(checkedProperties(drilledBox.orThrow()).volume, checkedProperties(Rounds.remove(body, pieces).orThrow()).volume, 1e-9)
    }

    /** A fillet a hole parts in two is one fillet still: resized by either piece, both pieces are of the radius asked. */
    @Test
    fun aFilletAHoleCutsInTwoIsResizedAsOneByEitherPiece() {
        val body = crossed(3.0)
        val smaller = Booleans.subtract(
            edged(2.0),
            cylinder(3.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 2.0, -10.0)), "hole"),
        ).orThrow()
        Rounds.of(body).map { it.face }.forEach { piece ->
            val resized = Rounds.resize(body, setOf(piece), 2.0).orThrow()
            assertNear(checkedProperties(smaller).volume, checkedProperties(resized).volume, 1e-9, "resized by ${piece.value}:")
            assertEquals(listOf(2.0, 2.0), Rounds.of(resized).map { round(it.radius) }, "both pieces at 2")
        }
    }

    /** A block's top front edge rounded at [radius] either side of a slot across it, a hole bored down through the round beyond the slot. */
    private fun slottedAndBored(radius: Double): Body {
        val slotted = Booleans.subtract(box(40.0, 30.0, 20.0), box(4.0, 13.0, 7.0, Vec3(10.0, -1.0, 14.0), "slot")).orThrow()
        val rim = { body: Body, before: Boolean ->
            Blends.edgesBetween(body, FaceName("box.side0"), FaceName("box.top")).filter { (it.midpoint.x < 10.0) == before }
        }
        val near = Blends.fillet(slotted, rim(slotted, true), radius, "round").orThrow()
        val both = Blends.fillet(near, rim(near, false), radius, "round").orThrow()
        return Booleans.subtract(both, cylinder(1.0, 40.0, Frame.WORLD.copy(origin = Vec3(26.0, 1.2, -10.0)), "hole")).orThrow()
    }

    /**
     * A fillet a slot parts in two, a hole opening in one piece of it: dragged by either piece both are the fillet of
     * the radius the drag asks for, each under the name it had.
     */
    @Test
    fun aFilletASlotPartsIsDraggedAsOneThoughAHoleOpensInOnePiece() {
        val body = slottedAndBored(3.0)
        Rounds.of(body).forEach { piece ->
            listOf(-0.4, 0.5).forEach { by ->
                val dragged = Shells.moveFace(body, piece.face, by).orThrow()
                val built = slottedAndBored(piece.radiusMovedBy(by))
                assertNear(checkedProperties(built).volume, checkedProperties(dragged).volume, 1e-9, "${piece.face.value} dragged $by:")
                assertEquals(body.faces.map { it.name }.toSet(), dragged.faces.map { it.name }.toSet(), "every face named as it was")
            }
        }
    }

    /** A hole that opens into a fillet alone comes off with it, the hole running on up to the sharp edge. */
    @Test
    fun aFilletAHoleOpensIntoComesOffWithTheHoleRunningUpToTheSharpEdge() {
        val body = crossed(1.0)
        val round = Rounds.of(body).single().face
        val drilledBox = Booleans.subtract(
            box(60.0, 40.0, 10.0, name = "plate"),
            cylinder(1.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 2.0, -10.0)), "hole"),
        )
        assertNear(
            checkedProperties(drilledBox.orThrow()).volume,
            checkedProperties(Rounds.remove(body, setOf(round)).orThrow()).volume,
            1e-9,
        )
    }

    /** The plate with the edges [chosen] rounded at [radius]. */
    private fun rounded(radius: Double, chosen: (Edge) -> Boolean): Body {
        val plate = box(60.0, 40.0, 10.0, name = "plate")
        return Blends.fillet(plate, plate.edges.filter(chosen), radius, "round").orThrow()
    }

    /**
     * Fillets that run on into each other are one: every edge of a block rounded, the balls at its corners among them,
     * all come off together to the block, and go back at another radius as the block rounded at that radius.
     */
    @Test
    fun aChainOfFilletsWithBallsAtItsCornersComesOffAndGoesBackWhole() {
        val body = rounded(2.0) { true }
        val round = Rounds.of(body).first()
        assertEquals(20, round.chain.size, "twelve fillets and eight balls")
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Rounds.remove(body, setOf(round.face)).orThrow()).volume, 1e-9, "the block")
        val wider = Rounds.resize(body, setOf(round.face), 3.0).orThrow()
        assertNear(checkedProperties(rounded(3.0) { true }).volume, checkedProperties(wider).volume, 1e-9, "rounded at 3")
        assertEquals(body.faces.map { it.name }.toSet(), wider.faces.map { it.name }.toSet(), "every face named as it was")
    }

    /** The top's four edges rounded meet in mitres at the upright corners: one chain, off and back together. */
    @Test
    fun filletsMeetingInMitresAreOneChain() {
        val top = { edge: Edge -> edge.midpoint.z > 9.0 }
        val body = rounded(2.0, top)
        val round = Rounds.of(body).first()
        assertEquals(4, round.chain.size)
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Rounds.remove(body, setOf(round.face)).orThrow()).volume, 1e-9, "the block")
        assertNear(
            checkedProperties(rounded(3.0, top)).volume,
            checkedProperties(Rounds.resize(body, setOf(round.face), 3.0).orThrow()).volume,
            1e-9,
        )
    }
}
