package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The most chords read for each knot traced: a few near each cell's centre, a fifth above the most measured (9.4). */
private const val CHORDS_PER_KNOT = 12

private const val MINOR = 3.0
private const val ROOM = 4.0
private const val HEIGHT = 0.5
private const val TILT = -0.05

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
}
