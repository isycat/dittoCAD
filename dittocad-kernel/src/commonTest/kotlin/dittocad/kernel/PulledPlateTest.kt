package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val LONG = 60.0
private const val WIDE = 40.0
private const val THICK = 10.0
private const val HOLE = 5.0
private const val ROUND = 1.0
private const val SLOT_LONG = 20.0
private const val SLOT_WIDE = 6.0

private const val SLANT = 0.5
private const val FAR = 200.0

/** The most cells a move of the cut frustum's flat looks at for where its faces now meet, a quarter above what it takes. */
private const val CUT_CELLS = 25_000L

private const val FOOT = 10.0
private const val CROWN = 6.0
private const val TALL = 8.0

/**
 * A flat face whose holes are rounded where they open in it (report 379: the top of a round table's plate, with five
 * rounded holes, would not be pulled, its handle held at nothing). The rounds run smoothly into the face, so moved
 * alone it leaves them: pulled up it no longer meets them at all. The face takes them with it, each as it is, and the
 * walls they run into, which run on along the pull, stretch.
 */
class PulledPlateTest {
    /** A 60 by 40 by 10 plate with a hole of radius 5 down through it at (20, 20), rounded by 1 where it opens in the top. */
    private fun plate(thick: Double = THICK): Body {
        val hole = cylinder(HOLE, 4 * THICK, Frame.WORLD.copy(origin = Vec3(20.0, 20.0, -THICK)))
        return rounded(Booleans.subtract(box(LONG, WIDE, thick), hole).orThrow())
    }

    /** The plate, [thick] through, cut off on a slant through its hole: the cut meets the hole's round at an angle. */
    private fun slantCut(thick: Double = THICK): Body {
        val across = Vec3(1.0, 0.0, SLANT).normalized()
        val up = across cross Vec3.Y
        val cut = Solids.box(
            Vec3(FAR, FAR, FAR),
            "cut",
            Frame(Vec3(22.0, 0.0, THICK) - (Vec3.Y + up) * (FAR / 2), across, Vec3.Y),
        ).orThrow()
        return Booleans.subtract(plate(thick), cut).orThrow()
    }

    /** The plate with a 20 by 6 slot through it too, its four straight rims rounded and meeting in a mitre at each corner. */
    private fun slotted(): Body {
        val hole = cylinder(HOLE, 4 * THICK, Frame.WORLD.copy(origin = Vec3(20.0, 20.0, -THICK)))
        val slot = box(SLOT_LONG, SLOT_WIDE, 4 * THICK, Vec3(32.0, 17.0, -THICK), "slot")
        val cut = Booleans.subtract(Booleans.subtract(box(LONG, WIDE, THICK), hole).orThrow(), slot).orThrow()
        return rounded(cut)
    }

    /** [body] with every edge of its top face but those of its outline rounded. */
    private fun rounded(body: Body): Body {
        val sides = body.faces.filter { it.name.value.startsWith("box.side") }
        val rims = top(body).edges.filter { edge -> sides.none { edge in it.edges } }
        return Blends.fillet(body, rims, ROUND, "round").orThrow()
    }

    private fun top(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.normalAt(face.edges.first().midpoint).z > 0.5
    }

    private val holed = LONG * WIDE - PI * HOLE * HOLE

    @Test
    fun aFlatFaceWithARoundedHoleIsPulledOutAndInWithItsRound() {
        val plate = plate()
        val was = checkedProperties(plate).volume
        listOf(3.0, -3.0).forEach { by ->
            val pulled = Shells.moveFace(plate, top(plate).name, by).orThrow()
            assertNear(
                was + by * holed,
                checkedProperties(pulled).volume,
                what = "pulled by $by, as much more plate as its walls are taller:",
            )
            assertEquals(plate.faces.map { it.name }, pulled.faces.map { it.name }, "every face keeps its name")
            val round = pulled.faces.single { it.surface is Torus }.surface as Torus
            assertNear(Vec3(20.0, 20.0, THICK - ROUND + by), round.frame.origin, what = "the round goes with the face:")
            assertEquals(ROUND, round.minor, 1e-12, "and keeps its radius")
        }
    }

    @Test
    fun aFlatFaceWithARoundedSlotIsPulledWithItsRoundsAndTheirMitres() {
        val plate = slotted()
        val was = checkedProperties(plate).volume
        val pulled = Shells.moveFace(plate, top(plate).name, 2.0).orThrow()
        assertNear(was + 2.0 * (holed - SLOT_LONG * SLOT_WIDE), checkedProperties(pulled).volume, what = "pulled by 2:")
        assertEquals(plate.faces.size, pulled.faces.size, "no face added and none lost")
    }

    @Test
    fun aFlatFaceWithARoundedHoleGoesInAsFarAsThePlateIsThickAndOutWithoutEnd() {
        val plate = plate()
        val range = Shells.moveRange(plate, top(plate).name)
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "nothing stops it going out")
        assertTrue(range.start in -THICK..-THICK + 1e-3, "in until nothing of the plate is left: ${range.start}")
        val thin = Shells.moveFace(plate, top(plate).name, -(THICK - ROUND / 2)).orThrow()
        assertNear(
            checkedProperties(plate(ROUND / 2)).volume,
            checkedProperties(thin).volume,
            what = "as a plate made that thin and rounded:",
        )
    }

    @Test
    fun aHoleMovedAcrossItsPlateTakesItsRoundWithIt() {
        val plate = plate()
        val hole = plate.faces.single { it.surface is Cylinder }
        val moved = Shells.shiftFace(plate, hole.name, Vec3(10.0, -5.0, 0.0)).orThrow()
        assertNear(checkedProperties(plate).volume, checkedProperties(moved).volume, 1e-6, "as much plate as before:")
        val round = moved.faces.single { it.surface is Torus }.surface as Torus
        assertNear(Vec3(30.0, 15.0, THICK - ROUND), round.frame.origin, what = "the round goes with the hole:")
    }

    @Test
    fun aRoundCarriedPastAFaceItMeetsAtAnAngleMeetsItAnew() {
        val cut = slantCut()
        val pulled = Shells.moveFace(cut, top(cut).name, 2.0).orThrow()
        assertNear(
            checkedProperties(slantCut(THICK + 2.0)).volume,
            checkedProperties(pulled).volume,
            what = "the thicker plate cut the same:",
        )
        assertEquals(cut.faces.map { it.name }, pulled.faces.map { it.name }, "every face keeps its name")
    }

    @Test
    fun aFaceMovedAcrossARoundSearchesForNoLineTheRoundTouchesOn() {
        val cut = cutFrustum(1.0)
        val flat = cut.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
        val before = TracingWork.cells
        val moved = Shells.moveFace(cut, flat.name, 2.0).orThrow()
        val searched = TracingWork.cells - before
        assertNear(checkedProperties(cutFrustum(3.0)).volume, checkedProperties(moved).volume, what = "the frustum cut further out:")
        assertTrue(searched <= CUT_CELLS, "the move looked at $searched cells for where surfaces meet")
    }

    /** A cone's frustum 10 wide at its foot, [crown] at its crown and [tall] tall, its crown's rim rounded by 1. */
    private fun frustum(crown: Double = CROWN, tall: Double = TALL): Body {
        val path = listOf(Vec2(FOOT, 0.0), Vec2(crown, tall), Vec2(0.0, tall), Vec2(0.0, 0.0)).map(Segment::LineTo)
        val whole = Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "f",
        ).orThrow()
        val wall = whole.faces.single { it.surface !is Plane }
        return Blends.fillet(whole, Blends.edgesBetween(whole, wall.name, top(whole).name), ROUND, "round").orThrow()
    }

    /** The frustum cut off flat [at] from its axis: the cut crosses the round and the cone it runs out on. */
    private fun cutFrustum(at: Double): Body =
        Booleans.subtract(frustum(), box(4 * FOOT, 4 * FOOT, 4 * TALL, Vec3(at, -2 * FOOT, -TALL), "cut")).orThrow()

    /**
     * A round that runs on into a slanted wall cannot be carried off it: it comes off, the face moves, and the rim where
     * the wall now meets the face is rounded anew, as the countersunk holes of the plate reported in 379 need.
     */
    @Test
    fun aRoundThatRunsOnIntoASlantedWallIsMadeAnewWhereTheFaceComesToRest() {
        val frustum = frustum()
        val moved = Shells.moveFace(frustum, top(frustum).name, 1.0).orThrow()
        val taller = frustum(CROWN + (CROWN - FOOT) / TALL, TALL + 1.0)
        assertNear(checkedProperties(taller).volume, checkedProperties(moved).volume, 1e-9, "the frustum a millimetre taller, rounded:")
        assertEquals(frustum.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
    }
}
