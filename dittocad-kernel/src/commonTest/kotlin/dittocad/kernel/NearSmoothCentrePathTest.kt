package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.boundedArea
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A wide hole that only just breaks through a block's floor meets it at a lip a few degrees sharp, its wall written as a
 * B-spline as a file writes one: the ball rolled along the lip has its centre path followed from a centre found beside
 * the lip, with no search of the region about it, and makes the round the hole's own cylinder makes. Searching the region
 * looked at cells as small as the faces' crossing angle asks all along the path: 60,824 for a half shaft's rim crossing
 * at 0.13°, most of that fillet's work.
 */
class NearSmoothCentrePathTest {
    @Test
    fun aNearlySmoothLipsCentrePathIsFollowedWithNoSearchAndMakesTheRoundTheCylinderMakes() {
        val own = rounded(TILT, splined = false)
        forgetLately()
        val (filed, cells) = counted { rounded(TILT, splined = true) }
        assertEquals(0L, cells, "cells searched")
        assertNear(checkedProperties(own).volume, checkedProperties(filed).volume, VOLUME, "the round on the written wall:")
    }

    /** Twice as shallow a lip asks no search either: the path is followed, whatever the angle. */
    @Test
    fun theSearchStaysNoneAsTheLipGrowsShallower() {
        listOf(TILT, TILT / 2).forEach { tilt ->
            forgetLately()
            val (_, cells) = counted { rounded(tilt, splined = true) }
            assertEquals(0L, cells, "cells searched at a lip ${tilt * 180 / PI}° sharp")
        }
    }

    /**
     * The round's surface is a pipe round the centre path, and two of its edges are the path's feet on the faces: each
     * point of those lies on the path's ring at the edge's own parameter, so drawing the round's boundary and measuring
     * it search the path no more for a lip twice as long, with twice the knots. Only its ends, where it meets the block's
     * sides, are found on the pipe. The round is read on a copy moved elsewhere, whose pipe and edges each move their own
     * copy of the path and have found nothing on it yet. Each point searched for took a dozen steps along the path.
     */
    @Test
    fun theRoundsEdgesAreReadOffItsCentrePathsRingsAsLongAsTheLipRuns() {
        val (short, long) = listOf(1, 2).map { lengths ->
            val round = rounded(TILT, splined = true, lengths).transformed(Transform.translation(Vec3(WIDTH, 0.0, 0.0)))
                .faces.single { it.surface is Pipe }
            val before = TraceWork.footSteps
            round.loops.single().parameterPolyline(round.surface, round.forward)
            round.boundedArea()
            TraceWork.footSteps - before
        }
        assertEquals(short, long, "steps along the centre path to draw and measure the round")
    }

    private fun <T> counted(work: () -> T): Pair<T, Long> = TracingWork.cells.let { before -> work() to TracingWork.cells - before }

    /** The block's floor rounded along the hole's lip on the +y side. */
    private fun rounded(tilt: Double, splined: Boolean, lengths: Int = 1): Body {
        val holed = holed(tilt, splined, lengths)
        val lip = holed.edges.single { it.curve is Line && abs(it.midpoint.z) < 1e-9 && abs(it.midpoint.y - HOLE * sin(tilt)) < 1e-9 }
        return Blends.fillet(holed, listOf(lip), SIZE, "lip").orThrow()
    }

    /**
     * A block with a hole of radius [HOLE] along x whose wall meets its floor [tilt] radians off it, the wall a B-spline
     * where [splined], the block [lengths] times [WIDTH] long along the hole.
     */
    private fun holed(tilt: Double, splined: Boolean, lengths: Int): Body {
        val long = WIDTH * lengths
        val hole = cylinder(HOLE, long + LENGTH - WIDTH, Frame(Vec3(-(long + LENGTH - WIDTH) / 2, 0.0, HOLE * cos(tilt)), Vec3.Y, Vec3.Z))
        val block = box(long, 2 * WIDTH, WIDTH, at = Vec3(-long / 2, -WIDTH, 0.0))
        val holed = Booleans.subtract(block, hole).orThrow()
        return if (splined) Body(holed.faces.map { if (it.surface is Cylinder) splined(it) else it }) else holed
    }

    /** [face] of a cylinder on the same cylinder written as a rational B-spline, a whole turn about it from below, where the hole breaks through. */
    private fun splined(face: Face): Face {
        val cylinder = face.surface as Cylinder
        val axis = cylinder.frame.z
        val along = { p: Vec3 -> (p - cylinder.frame.origin) dot axis }
        val x = Vec3(0.0, 0.0, -cylinder.radius)
        val y = axis cross x
        val ends = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(along)
        val corners = listOf(x, x + y, y, y - x, -x, -x - y, -y, x - y, x)
        val net = listOf(ends.min(), ends.max()).map { t -> corners.map { cylinder.frame.origin + axis * t + it } }
        val weights = List(2) { List(corners.size) { if (it % 2 == 0) 1.0 else sqrt(0.5) } }
        val turn = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
        val surface = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), turn, net, weights)
        val middle = face.edges.first().midpoint
        val outward = (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0
        return Face(surface, outward, face.loops, face.name)
    }

    private companion object {
        const val HOLE = 20.0
        const val LENGTH = 50.0
        const val WIDTH = 44.0
        const val SIZE = 0.4
        val TILT = 3.0 * PI / 180

        // The written wall lies on the cylinder to the rounding of its rational arcs; the solids' volumes agree as far.
        const val VOLUME = 1e-9
    }
}
