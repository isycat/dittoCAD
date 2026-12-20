package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.EdgeCrossings
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.EdgeContacts
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How many holes the plate's row holds, each [APART] on from the last both ways, their rims' boxes overlapping. */
private const val HOLES = 6
private const val APART = 5.0

/** As [APART], with the rims' boxes overlapping where each hole's wall lies clear of the next rim. */
private const val CLEAR = 5.5

/**
 * What the body check asks of a face's edges (regression case 381): no two that share no corner cross. The faulty face
 * here is put together from the faces of two sound plates, each with one hole: a top face that holds both holes'
 * loops, and the second hole's wall beside it.
 */
class EdgeCrossingsTest {
    private val tolerance = Tolerance.DEFAULT

    private fun holed(x: Double, radius: Double, name: String): Body =
        Booleans.subtract(box(60.0, 40.0, 10.0), cylinder(radius, 20.0, Frame(Vec3(x, 20.0, -5.0), Vec3.X, Vec3.Y), name)).orThrow()

    /** A plate's top with a hole of 5 mm at x = 20 and the loop of a hole of 3 mm at [x], that hole's wall with it. */
    private fun withBoth(x: Double): Body {
        val (wide, narrow) = holed(20.0, 5.0, "hole") to holed(x, 3.0, "pin")
        val top = wide.faceNamed(FaceName("box.top"))!!
        val loop = narrow.faceNamed(FaceName("box.top"))!!.loops.single { loop -> loop.coedges.all { it.edge.curve is Circle } }
        val both = Face(top.surface, top.forward, top.loops + loop, top.name)
        return Body(wide.faces.map { if (it === top) both else it } + narrow.faces.single { it.surface is Cylinder })
    }

    @Test
    fun circularTrimsCanCrossWhereBothWallsAreTangentToThePlane() {
        fun rounded(x: Double, radius: Double, name: String): Body {
            val body = holed(x, radius, name)
            val mouth = body.faceNamed(FaceName("box.top"))!!.edges.single { it.curve is Circle }
            return Blends.fillet(body, listOf(mouth), 0.8, name + "rim").orThrow()
        }
        val wide = rounded(20.0, 7.0, "wide")
        val top = wide.faceNamed(FaceName("box.top"))!!
        fun crossing(gap: Double, count: Int): Pair<Boolean, Long> {
            val narrow = rounded(20.0 + 7.8 + 3.8 + gap, 3.0, "narrow")
            val small = narrow.faceNamed(top.name)!!.loops.single { it.coedges.all { use -> use.edge.curve is Circle } }
            val both = Face(top.surface, top.forward, top.loops + small, top.name)
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val combined = Body((wide.faces - top) + both + narrow.faces.single { it.surface is Torus } + far)
            val check = EdgeCrossings(tolerance)
            return (check.of(combined, listOf(both)) != null) to check.asked
        }
        val hit = crossing(-0.1, 10)
        assertTrue(hit.first)
        assertEquals(hit, crossing(-0.1, 1000))
        assertTrue(!crossing(0.0, 10).first)
        assertTrue(!crossing(0.1, 10).first)
    }

    private fun said(body: Body) = BodyCheck.findings(body, tolerance).map { it.message }

    /**
     * Two holes whose rims cross on the top: the check of a body that is a result says so, naming the face and the two
     * walls. The check of a body on the way of a move made in steps does not ask it: a hole carried across a plate
     * passes other rims on its way, and that body is never given back.
     */
    @Test
    fun edgesThatCrossAreAFindingOfABodyGivenBackAndNotOfOneOnItsWay() {
        val crossing = withBoth(24.0)
        val found = said(crossing).filter { "cross" in it }
        assertTrue(found.any { it.startsWith("two edges of box.top cross") && "hole.side0" in it && "pin.side0" in it }, "$found")
        assertEquals(emptyList(), BodyCheck.findingsOnItsWay(crossing, tolerance).map { it.message }.filter { "cross" in it })
    }

    /**
     * A face a move rebuilds is asked again only for the pairs of its edges the move changed: the others, and the
     * surfaces beside them, are the face's it was made from, found with none crossing. A plate's top holds a row of
     * holes whose rims' boxes overlap their neighbours'; one hole widened leaves the top's other rims as they were. The
     * plate's own faces, held here as no check has asked them, as a file's checked at its own fit, are asked on the
     * first step of a drag and kept for the rest.
     */
    @Test
    fun aRebuiltFaceAsksOnlyThePairsAMoveChanged() {
        val plate = (0 until HOLES).fold(box(60.0, 40.0, 10.0)) { solid, i ->
            val at = Vec3(APART * (i + 1), APART * (i + 1), -5.0)
            Booleans.subtract(solid, cylinder(3.0, 20.0, Frame(at, Vec3.X, Vec3.Y), "h$i")).orThrow()
        }
        val unasked = { solid: Body -> Body(solid.faces.map { Face(it.surface, it.forward, it.loops, it.name) }) }
        val start = unasked(plate)
        val hole = plate.faces.first { it.name.value.startsWith("h0") }.name
        val widened = Shells.moveFace(plate, hole, -0.5, tolerance).orThrow()
        val steps = (0 until 2).map {
            EdgeCrossings(tolerance).also { step -> assertEquals(null, step.of(unasked(widened), before = listOf(start))) }
        }
        val anew = EdgeCrossings(tolerance)
        assertEquals(null, anew.of(unasked(widened)))
        assertTrue(anew.asked >= 4L * (HOLES - 1), "pairs asked of the whole: ${anew.asked}")
        assertTrue(steps.first().asked >= anew.asked, "the first step asks the start's faces: ${steps.first().asked}")
        assertTrue(steps.last().asked <= 4L, "pairs asked of what the move changed: ${steps.last().asked} of ${anew.asked}")
    }

    /**
     * A move asks where a moved edge passes through the surface beside it only of edges whose box that surface passes
     * through: a plate's top raised over a row of holes, each rim's box overlapping the next one's where the holes'
     * walls lie well clear of it, seeks no rim along another.
     */
    @Test
    fun aRaisedTopSeeksNoRimAlongAnotherClearOfItsWall() {
        val plate = (0 until HOLES).fold(box(60.0, 40.0, 10.0)) { solid, i ->
            val at = Vec3(CLEAR * (i + 1), CLEAR * (i + 1), -5.0)
            Booleans.subtract(solid, cylinder(3.0, 20.0, Frame(at, Vec3.X, Vec3.Y), "h$i")).orThrow()
        }
        val before = MoveWork.contacts
        checkedProperties(Shells.moveFace(plate, FaceName("box.top"), 0.5, tolerance).orThrow())
        assertEquals(0L, MoveWork.contacts - before, "rims sought along others")
    }

    /**
     * Where a move seeks a moved edge through the surface beside it, the check of what it made seeks the same edge
     * through the same surface again: it is given what the move found. A plate's top raised over a row of holes whose
     * rims' boxes overlap seeks each rim along the next once, in the move.
     */
    @Test
    fun theCheckOfAMoveSeeksNoEdgeTheMoveSought() {
        val plate = (0 until HOLES).fold(box(60.0, 40.0, 10.0)) { solid, i ->
            val at = Vec3(APART * (i + 1), APART * (i + 1), -5.0)
            Booleans.subtract(solid, cylinder(3.0, 20.0, Frame(at, Vec3.X, Vec3.Y), "h$i")).orThrow()
        }
        val (asked, sought) = MoveWork.contacts to EdgeContacts.sought
        val raised = Shells.moveFace(plate, FaceName("box.top"), 0.5, tolerance).orThrow()
        val moved = MoveWork.contacts - asked
        assertTrue(moved > 0L, "rims sought along others in the move")
        assertEquals(moved, EdgeContacts.sought - sought, "rims sought in the move and its check")
        checkedProperties(raised)
    }

    /**
     * The last step of a move made in steps is a result: a hole carried to where its rim crosses another's is not left
     * with its faces stretched across the other's. It is bored again there, and the two run into each other.
     */
    @Test
    fun aHoleCarriedToWhereItsRimCrossesAnothersRunsIntoIt() {
        val pinAt = { x: Double -> cylinder(3.0, 20.0, Frame(Vec3(x, 20.0, -5.0), Vec3.X, Vec3.Y), "pin") }
        val plate = Booleans.subtract(holed(20.0, 5.0, "hole"), pinAt(40.0)).orThrow()
        val pin = plate.faces.single { (it.surface as? Cylinder)?.radius == 3.0 }.name
        checkedProperties(Shells.shiftFace(plate, pin, Vec3(-8.0, 0.0, 0.0)).orThrow())
        val crossed = checkedProperties(Shells.shiftFace(plate, pin, Vec3(-16.0, 0.0, 0.0)).orThrow())
        val both = checkedProperties(Booleans.subtract(holed(20.0, 5.0, "hole"), pinAt(24.0)).orThrow())
        assertNear(both.volume, crossed.volume, 1e-6, "the plate less both holes where they now are")
    }

    /**
     * A hole that lies inside a wider hole, as one held on the wider one's axis came to (regression case 385): nothing
     * crosses, every edge is used as often as before and the loops' areas add up to more than nothing, and the face
     * is still no region of its plane. It is the finding of a hole left outside what the rest of its face's boundary
     * bounds, on a flat face as on a curved one. Two holes side by side are what a plate has.
     */
    @Test
    fun aHoleInsideAnotherHoleIsAFindingAndHolesSideBySideAreNot() {
        val inside = said(withBoth(20.0)).filter { "hole of box.top" in it }
        assertEquals(listOf("a hole of box.top lies outside what the rest of its boundary bounds"), inside)
        val beside = said(withBoth(40.0))
        assertTrue(beside.none { "hole of box.top" in it || "cross" in it }, "$beside")
        assertEquals(emptyList(), said(holed(20.0, 5.0, "hole")), "a sound plate")
    }

    /**
     * A disc with a grid of holes: the rim's box holds every hole, so each hole's rim is asked against it, both ways. A
     * hole's rim against the disc's wall, a cylinder that passes nowhere near it, is told without a search; only the
     * rim against each hole's own wall, and the holes nearest the rim, are sought along the curve. Asked side by side,
     * the faces find what they find one after another, and count the same; asked again, a face is not asked anew.
     */
    @Test
    fun aRimAgainstAWallFarFromItIsToldWithoutASearch() {
        val holes = (-1..1).flatMap { i -> (-1..1).map { j -> Vec3(i * PITCH, j * PITCH, -5.0) } }
        val made = holes.foldIndexed(cylinder(DISC, 10.0, name = "disc")) { at, plate, centre ->
            Booleans.subtract(plate, cylinder(HOLE, 20.0, Frame(centre, Vec3.X, Vec3.Y), "hole$at")).orThrow()
        }
        // The Boolean's own check asked its faces already: the same faces anew, never asked.
        val disc = { Body(made.faces.map { Face(it.surface, it.forward, it.loops, it.name) }) }
        assertEquals(0L, EdgeCrossings(tolerance).also { it.of(made) }.asked, "faces a check asked before are not asked anew")
        val holed = disc()
        val alone = EdgeCrossings(tolerance).also { assertEquals(null, it.of(holed)) }
        assertTrue(alone.asked >= 4L * holes.size, "each hole's rim asked against the disc's, both ways, on both faces: ${alone.asked}")
        val unsought = alone.asked - alone.sought
        assertTrue(unsought >= 2L * holes.size, "a rim against the disc's far wall is not sought: ${alone.sought} of ${alone.asked}")
        val sideBySide = EdgeCrossings(tolerance).also { assertEquals(null, it.of(disc(), tasks = Tasks.ONE_BY_ONE)) }
        assertEquals(alone.asked to alone.sought, sideBySide.asked to sideBySide.sought)
        assertEquals(emptyList(), said(holed), "a sound disc")
    }

    /**
     * Whether two edges of a face cross turns on those edges and on the surface beside each, not on which face lies on
     * that surface. A hole's wall made anew on its surface, as a Boolean that cuts the wall leaves it: the disc's top
     * beside it, whose rim is asked against every hole's, is not asked again; only the wall made anew is.
     */
    @Test
    fun aFaceBesideOneMadeAnewOnItsSurfaceIsNotAskedAgain() {
        val made = listOf(-PITCH, PITCH).foldIndexed(cylinder(DISC, 10.0, name = "disc")) { at, plate, x ->
            Booleans.subtract(plate, cylinder(HOLE, 20.0, Frame(Vec3(x, 0.0, -5.0), Vec3.X, Vec3.Y), "hole$at")).orThrow()
        }
        assertEquals(0L, EdgeCrossings(tolerance).also { it.of(made) }.asked, "the Boolean's own check asked every face")
        val anew = { face: Face -> Face(face.surface, face.forward, face.loops, face.name) }
        val with = { face: Face, copy: Face -> Body(made.faces.map { if (it === face) copy else it }) }
        // What a face asks alone is counted on a copy of it, since a face asked keeps its answer.
        val alone = { face: Face ->
            anew(face).let { copy -> EdgeCrossings(tolerance).also { it.of(with(face, copy), listOf(copy)) }.asked }
        }
        val top = made.faces.first { it.loops.size == 3 }
        val wall = made.faces.first { it.surface is Cylinder && (it.surface as Cylinder).radius == HOLE }
        assertTrue(alone(top) > 0L, "the top's rim is asked against the holes' rims")
        val asked = EdgeCrossings(tolerance).also { assertEquals(null, it.of(with(wall, anew(wall)))) }.asked
        assertEquals(alone(wall), asked, "only the wall made anew is asked, not the faces beside it")
    }

    private companion object {
        const val DISC = 50.0
        const val HOLE = 4.0
        const val PITCH = 15.0
    }
}
