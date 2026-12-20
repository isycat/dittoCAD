package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.touchingCurves
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The most chords read for each knot traced: a few near each cell's centre, a fifth above the most measured (9.4). */
private const val CHORDS_PER_KNOT = 12

private const val MINOR = 3.0
private const val ROOM = 4.0
private const val HEIGHT = 0.5
private const val TILT = -0.05

/** A one-degree draft, as Wabeco's slots have, and the round and fillet radii round its corners and rim. */
private const val DRAFT = PI / 180
private const val CORNER = 5.0
private const val RIM = 0.5

/**
 * The most cells a drafted corner's move may search: those where its rim's fillet meets it (19474) for each of the
 * three ways the move is tried (as it is, with the corner split, with the fillets beside it taken off), with room.
 */
private const val CORNER_CELLS = 60_000L

/**
 * Whether a branch traced already runs through a cell reads only the chords near it, however long the branch (owner
 * report 402: every cell read every piece of every branch, and the range of a face of Wabeco's base spent most of its
 * time there). The work is counted, whatever else the machine does.
 */
class TracingWorkTest {
    /** The chords read tracing where a slanted plane cuts a torus of radius [major], with the knots traced. */
    private fun traced(major: Double): Pair<Long, Int> {
        val torus = Torus(Frame.WORLD, major, MINOR)
        val plane = Plane(Frame.fromZ(Vec3(0.0, 0.0, HEIGHT), Vec3(TILT, 0.0, 1.0)))
        val reach = major + ROOM
        val before = TraceWork.chordsRead
        val curves = assertIs<SurfaceIntersection.Curves>(
            intersect(plane, torus, Tolerance.DEFAULT, Aabb(Vec3(-reach, -reach, -ROOM), Vec3(reach, reach, ROOM))),
        ).curves.map { assertIs<IntersectionCurve>(it) }
        return (TraceWork.chordsRead - before) to curves.sumOf { it.knots.size }
    }

    @Test
    fun aCellReadsOnlyTheChordsNearIt() {
        listOf(10.0, 160.0).forEach { major ->
            val (read, knots) = traced(major)
            assertTrue(read <= CHORDS_PER_KNOT * knots, "a torus of radius $major read $read chords for $knots knots")
        }
    }

    /**
     * A plane touches a cone along a curve only where it holds the apex, so a plane beside a drafted corner's cone that
     * does not is never traced for one: a 0.5 mm move of such a cone traced each drafted side for touching curves, two
     * million cells each, four seconds in all.
     */
    @Test
    fun aPlaneIsNotTracedForCurvesItCannotTouchAConeAlong() {
        val cone = Cone(Frame.WORLD, CORNER, -DRAFT)
        val side = Plane(Frame.fromZ(Vec3(CORNER + RIM, 0.0, 0.0), Vec3(1.0, 0.0, DRAFT)))
        val before = TracingWork.cells
        assertEquals(
            emptyList(),
            touchingCurves(side, cone, Tolerance.DEFAULT, Aabb(Vec3(-ROOM, -ROOM, -ROOM), Vec3(ROOM, ROOM, ROOM) * 4.0)),
        )
        assertEquals(0L, TracingWork.cells - before, "cells searched for touching curves")
        val sides = (0..3).map { FaceName("box.side$it") }.toSet()
        val body = box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, CORNER, "f").orThrow()
        val drafted = Shells.draft(
            rounded,
            rounded.faces.map {
                it.name
            }.filter { it in sides || it.value.startsWith("f") }.toSet(),
            DRAFT,
            Frame.WORLD,
        )
            .orThrow()
        val filleted = Blends.fillet(drafted, checkNotNull(drafted.faceNamed(FaceName("box.top"))).edges, RIM, "t").orThrow()
        val moving = TracingWork.cells
        Shells.moveFace(filleted, FaceName("f[box.side0|box.side1]"), -RIM)
        assertTrue(TracingWork.cells - moving <= CORNER_CELLS, "a drafted corner moved searched ${TracingWork.cells - moving} cells")
    }

    /**
     * Two cones about different axes touch only along a line through both apexes: two drafted ends of a slot, on
     * parallel axes 18 mm apart, are not traced for a curve they touch along (regression case 401: 685 thousand cells
     * each time Wabeco's face121 was pulled), and a cone moved along one of its own lines touches the first along it.
     */
    @Test
    fun twoConesAreNotTracedForTheLineTheyTouchAlong() {
        val near = Cone(Frame.WORLD, CORNER, -DRAFT)
        val far = Cone(Frame(Vec3(SLOT, 0.0, 0.0), Vec3.X, Vec3.Y), CORNER * WIDER, -DRAFT)
        val region = Aabb(Vec3(-ROOM, -ROOM, -ROOM) * 10.0, Vec3(ROOM, ROOM, ROOM) * 10.0)
        val before = TracingWork.cells
        assertEquals(emptyList(), touchingCurves(near, far, Tolerance.DEFAULT, region))
        val line = Vec3(HALF, 0.0, 1.0)
        val slid = Cone(Frame(line * ROOM, Vec3.X, Vec3.Y), 1.0, HALF)
        val touching = touchingCurves(Cone(Frame.WORLD, 1.0, HALF), slid, Tolerance.DEFAULT, region)
        assertEquals(0L, TracingWork.cells - before, "cells searched for touching curves")
        val along = assertIs<Line>(touching.single())
        assertTrue((along.direction cross line.normalized()).length <= 1e-12, "touching along ${along.direction}")
    }
}

/** Apart and how much wider the far end of Wabeco's slot is than the near one, as face121's cones are; a cone's slope. */
private const val SLOT = 18.0
private const val WIDER = 5.648
private const val HALF = 0.5
