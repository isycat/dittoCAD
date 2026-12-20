package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The most a range asks of a fillet its face comes to at its end, a quarter above what it takes. */
private const val RANGE_ASKS = 11_000L

/**
 * One face moved along its normal, its neighbours stretching to meet it (regression case 272): no face added, none cut,
 * as far as the faces round it allow.
 */
class FaceMoveTest {
    /** A 70 by 40 by 20 plate with a hole of [radius] cut down through it at (70, 20), splitting its end face in two. */
    private fun notched(radius: Double = 8.0): Body {
        val plate = box(70.0, 40.0, 20.0)
        val hole = cylinder(radius, 40.0, Frame.WORLD.copy(origin = Vec3(70.0, 20.0, -10.0)))
        return Booleans.subtract(plate, hole).orThrow()
    }

    /** The piece of the notched plate's end face on the low side of the hole. */
    private fun lowPiece(plate: Body) = plate.faces.first { face ->
        val at = face.edges.first().startVertex.position
        abs(face.normalAt(at).x - 1.0) < 1e-9 && face.bounds.maxY < 20.0
    }

    /**
     * A face moved asks nothing of what it leaves in place. A file's solid kept the press-pull handle busy for minutes:
     * every edge of it was met again for each move tried, and a fillet a file brings, which no move offsets, refused
     * them all. The front of a block moves in as far as its top allows with the fillet at its back asked nothing, and
     * its range asks the fillet only whether the front could go on where it comes to it, the top closed up.
     */
    @Test
    fun aFaceMovedAsksNothingOfAFilletItDoesNotTouch() {
        val block = filletedBlock()
        val fillet = block.faces.first { it.name == FaceName("fillet") }
        val front = block.faces.first { it.name == FaceName("front") }
        val volume = checkedProperties(block).volume
        val asked = (fillet.surface as BSplineSurface).evaluations
        val range = Shells.moveRange(block, front.name)
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "out without end")
        assertTrue(abs(range.start + 5.0) <= 1e-3, "in until the top closes up at the fillet: $range")
        val ranged = (fillet.surface as BSplineSurface).evaluations - asked
        assertTrue(ranged <= RANGE_ASKS, "the range asked $ranged evaluations of the fillet")
        val moved = Shells.moveFace(block, front.name, 2.0).orThrow()
        assertEquals(asked + ranged, (fillet.surface as BSplineSurface).evaluations, "what the move asked of the fillet's surface")
        assertTrue(moved.faces.any { it === fillet }, "the fillet is the face it was")
        assertNear(volume + 2.0 * front.area(), checkedProperties(moved).volume, 1e-9, "deeper by 2")
    }

    @Test
    fun aBlocksTopMovesUpItsSidesStretchingAndNoFaceAdded() {
        val block = box(30.0, 20.0, 10.0)
        val top = block.faces.first { it.normalAt(it.edges.first().startVertex.position).z > 0.99 }.name
        // Up without limit, the body's size none (report 311); down until the block would close up at its height.
        val range = Shells.moveRange(block, top)
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "up without end")
        assertTrue(abs(range.start + 10.0) <= 1e-3, "down to a micrometre short of its height: $range")
        val moved = Shells.moveFace(block, top, 5.0).orThrow()
        assertNear(30.0 * 20.0 * 15.0, checkedProperties(moved).volume, what = "taller by 5")
        assertEquals(block.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the same faces, no new one")
    }

    /**
     * A floor raised goes on past the low side of a slanted rim above it, the rim then ending where the floor meets it,
     * as the body cut there would (report 166), until it reaches the rim's high side and nothing is left.
     */
    @Test
    fun aFloorRaisedPastTheLowSideOfASlantedRimAboveItIsTheBodyCutThere() {
        val slant = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
            .transformed(Transform.translation(Vec3(0.0, 0.0, 15.0)) after Transform.rotation(Vec3.X, SLANT))
        val slanted = Booleans.subtract(cylinder(10.0, 20.0), slant).orThrow()
        val range = Shells.moveRange(slanted, FaceName("cylinder.bottom"))
        val (low, high) = 15.0 - 10.0 * tan(SLANT) to 15.0 + 10.0 * tan(SLANT)
        assertTrue(abs(range.start + high) <= 2e-3, "up as far as the rim's high side at $high: $range")
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "and down without end")
        val raised = (low + high) / 2.0
        val cut = Booleans.subtract(slanted, box(40.0, 40.0, raised, Vec3(-20.0, -20.0, 0.0), "below")).orThrow()
        val moved = Shells.moveFace(slanted, FaceName("cylinder.bottom"), -raised).orThrow()
        assertNear(checkedProperties(cut).volume, checkedProperties(moved).volume, 1e-9, "raised past the low side, the body cut there")
    }

    @Test
    fun aPieceOfTheEndFacePressedInGoesAsFarAsTangentWithTheHole() {
        val plate = notched()
        val piece = lowPiece(plate)
        val range = Shells.moveRange(plate, piece.name)
        // To tangency itself (owner): at 8 mm exactly the
        // piece meets the hole's wall along the line they touch on, and the range says 8, not a float just short of it.
        assertEquals(-8.0, range.start, "in as far as tangency with the hole")
        val touching = Shells.moveFace(plate, piece.name, -8.0).orThrow()
        assertEquals(plate.faces.map { it.name }.toSet(), touching.faces.map { it.name }.toSet(), "no face added, none cut")
        val quarter = (8.0 * 20.0 - 16.0 * PI) * 20.0
        assertNear(checkedProperties(plate).volume - quarter, checkedProperties(touching).volume, 1e-9, "the strip up to the hole's side")
        assertTrue(abs(range.endInclusive - 8.0) <= 1e-3, "and out as far, the hole's wall stretching to meet it: $range")
        // Pressed in 5: the piece's corner on the hole slides round it, the volume going by the strip between.
        val pressed = Shells.moveFace(plate, piece.name, -5.0).orThrow()
        assertEquals(plate.faces.map { it.name }.toSet(), pressed.faces.map { it.name }.toSet(), "no face added, none cut")
        // The strip x in [65, 70], y from 0 to the hole's wall, through the plate's 20: what the press took. With u the
        // way in from x = 70, the wall stands at y = 20 - sqrt(64 - u^2).
        val under = 2.5 * sqrt(64.0 - 25.0) + 32.0 * asin(5.0 / 8.0)
        val area = 5.0 * 20.0 - under
        assertNear(checkedProperties(plate).volume - area * 20.0, checkedProperties(pressed).volume, 1e-9, "the strip taken")
    }

    /**
     * A hole whose radius no micrometre counts out: the range ends where the piece touches the hole's wall, as near as
     * a float says it, and the piece moved there leaves no sliver of a wall between them.
     */
    @Test
    fun aPiecePressedInTouchesAHoleOfARadiusNoMicrometreCountsOut() {
        val radius = 25.0 / 3.0
        val plate = notched(radius)
        val piece = lowPiece(plate)
        val range = Shells.moveRange(plate, piece.name)
        assertNear(-radius, range.start, 1e-13, "in as far as tangency with the hole")
        val touching = Shells.moveFace(plate, piece.name, range.start).orThrow()
        val quarter = (radius * 20.0 - PI * radius * radius / 4.0) * 20.0
        assertNear(checkedProperties(plate).volume - quarter, checkedProperties(touching).volume, 1e-9, "the strip up to the hole's side")
    }

    /**
     * A face pressed in past where the fillet beside it has room is moved with the fillet off, and the fillet put back
     * runs on past the side it no longer fits on (report 420): of a block 1.5 high its 2 mm round takes the whole side
     * and ends on the top.
     */
    @Test
    fun aMovePastWhereItsFilletFitsLeavesTheFilletRunningOnPastItsSide() {
        val box = box(10.0, 10.0, 10.0)
        val (bottom, side) = FaceName("box.bottom") to FaceName("box.side0")
        val rounded = Blends.fillet(box, Blends.edgesBetween(box, bottom, side), 2.0, "f").orThrow()
        val pressed = Shells.moveFace(rounded, bottom, -8.5).orThrow()
        val across = sqrt(4.0 - 0.25)
        val section = 2.0 * across - (across * 0.5 + 4.0 * asin(across / 2.0)) / 2 + 1.5 * (2.0 - across)
        assertNear(150.0 - 10.0 * section, checkedProperties(pressed).volume)
        assertNull(pressed.faceNamed(side), "nothing is left of the side")
    }

    /**
     * A side pressed in until the fillets round the bottom, on it and on the side across from it, have no room between
     * them leaves the two meeting in a ridge along the bottom (report 420; refused before, the radius too large): each
     * strip of the bottom, as far in from the nearest side as the next, is as long as the outline drawn that far in.
     */
    @Test
    fun aSidePressedUntilItsFilletsMeetLeavesThemMeetingInARidge() {
        val box = box(10.0, 10.0, 10.0)
        val (bottom, side) = FaceName("box.bottom") to FaceName("box.side0")
        val rim = (0..3).flatMap { Blends.edgesBetween(box, bottom, FaceName("box.side$it")) }
        val rounded = Blends.fillet(box, rim, 2.0, "f").orThrow()
        val rest = { u: Double -> 4 - u * u }
        val under = { u: Double -> 2 * (5 * u + 4 * u * u) - 5 * (u * sqrt(rest(u)) + 4 * asin(u / 2)) / 2 + 8 * rest(u).pow(1.5) / 3 }
        assertNear(50.0 - (under(2.0) - under(1.75)), checkedProperties(Shells.moveFace(rounded, side, -9.5).orThrow()).volume)
    }

    /**
     * A post's wall pressed in until the post is narrower than the fillet round its top is tried with the fillet off as
     * well, and the refusal says what stood in the way of each: that the fillet is wider than the post is the one a
     * reader can act on.
     */
    @Test
    fun aMoveRefusedWithItsFilletsOnAndOffSaysWhatStoodInTheWayOfEach() {
        val post = cylinder(5.0, 10.0)
        val (top, wall) = FaceName("cylinder.top") to FaceName("cylinder.side0")
        val rounded = Blends.fillet(post, Blends.edgesBetween(post, top, wall), 2.0, "f").orThrow()
        val refused = (Shells.moveFace(rounded, wall, -3.5) as Outcome.Failed).failure
        val (on, off) = refused.message.split(FaceMoves.AROUND).also { assertEquals(2, it.size, refused.message) }
        assertTrue("does not fit inside a curved face" in on, "with the fillet on: $on")
        assertTrue("the radius of 2 mm is larger than the radius of 1.5 mm" in off, "with the fillet off: $off")
    }

    private companion object {
        const val SLANT = 0.4
    }
}
