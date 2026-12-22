package dittocad.kernel.topology

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A groove across a plate with a bore coming up into it: the groove's face has the traced ring where the bore meets it
 * as a hole, well inside the lines and arcs it is bounded by. How far the face reaches along a slanted axis is had
 * from those, and the ring, whose box stays within it, is never searched for where it turns back along the axis. A
 * shell's walls are weighed pair by pair along such axes, each a little apart from the others, and every traced edge
 * was searched along each.
 */
class SpanAlongWorkTest {
    private fun grooved(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 6.0), "plate", Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bore = Solids.cylinder(1.0, 10.0, "bore", Frame.fromZ(Vec3(0.0, 0.0, -2.0), Vec3.Z)).orThrow()
        val groove = Solids.cylinder(3.0, 30.0, "groove", Frame.fromZ(Vec3(-15.0, 0.5, 7.0), Vec3.X)).orThrow()
        return Booleans.subtract(Booleans.subtract(plate, bore).orThrow(), groove).orThrow()
    }

    @Test
    fun aRingInsideTheFaceIsNotSearchedForItsReach() {
        val groove = grooved().faces.single { it.surface is Cylinder && it.name.value.startsWith("groove") }
        val ring = groove.edges.filter { it.curve is IntersectionCurve }
        assertTrue(ring.isNotEmpty(), "the bore meets the groove in a traced ring")
        groove.edges.forEach { it.bounds }
        val axis = Vec3(1.0, 2.0, 2.0).normalized()
        val before = TracingWork.extremeSearches
        val span = assertNotNull(groove.spanAlong(axis))
        assertEquals(0L, TracingWork.extremeSearches - before, "the ring searched for its extremes")
        val samples = groove.edges.flatMap { edge ->
            (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }
        }
        assertTrue(samples.all { (it dot axis) in span }, "the face reaches past $span")
    }

    @Test
    fun facesThatOverlapAtTheirCornersAreNotSearchedToTellThemApart() {
        val body = grooved()
        val groove = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("groove") }
        val bore = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
        assertTrue(bore.edges.any { it.curve is IntersectionCurve }, "the bore ends on the traced ring")
        (groove.edges + bore.edges).forEach { it.bounds }
        val axis = Vec3(1.0, 2.0, 2.0).normalized()
        val before = TracingWork.extremeSearches
        assertEquals(false, groove.apartAlong(bore, axis, Tolerance.DEFAULT.linear))
        assertEquals(0L, TracingWork.extremeSearches - before, "the ring searched for its extremes")
    }

    @Test
    fun overlappingCornersNeedNoCurveReadsHoweverManyHoles() {
        val axis = Vec3(1.0, 1.0, 1.0).normalized()
        for (count in listOf(10, 1000)) {
            val plate = Solids.box(Vec3(2.0 * count, 2.0, 1.0), "plate").orThrow()
            val top = plate.faces.maxBy { it.bounds.minZ }
            val bottom = plate.faces.minBy { it.bounds.maxZ }
            var reads = 0
            val holes = List(count) { i ->
                val circle = Circle(Frame(Vec3(2.0 * i + 1.0, 1.0, 1.0), Vec3.X, Vec3.Y), 0.5)
                val seam = Vertex(circle.point(0.0))
                val curve = object : Lazy<Curve> {
                    override val value: Curve get() = circle.also { reads++ }

                    override fun isInitialized() = true
                }
                Loop(listOf(Coedge(Edge(curve, 0.0, TWO_PI, seam, seam), false)))
            }
            var visited = 0
            val loops = object : AbstractList<Loop>() {
                override val size = holes.size + 1

                override fun get(index: Int): Loop = if (index == 0) top.loops.single() else holes[index - 1].also { visited++ }
            }
            val pierced = Face(top.surface, top.forward, loops, top.name)
            val before = reads
            val apart = pierced.apartAlong(bottom, axis, Tolerance.DEFAULT.linear)
            assertEquals(0, visited, "inner loops visited with $count holes")
            assertEquals(0, reads - before, "curve reads with $count holes")
            assertEquals(false, apart)
            assertEquals(apartBySpans(pierced, bottom, axis), apart)
        }
    }

    @Test
    fun facesAreToldApartAsTheirSpansAre() {
        val body = grooved()
        val axes = listOf(Vec3(1.0, 2.0, 2.0), Vec3(0.0, 1.0, 1.0), Vec3(3.0, -1.0, 5.0)).map(Vec3::normalized)
        val pairs = body.faces.flatMap { face -> body.faces.filter { it !== face }.map { face to it } }
        val before = TracingWork.extremeSearches
        pairs.flatMap { pair -> axes.map { pair to it } }.forEach { (pair, axis) ->
            val (face, other) = pair
            val said = face.apartAlong(other, axis, Tolerance.DEFAULT.linear)
            assertEquals(apartBySpans(face, other, axis), said, "${face.name} and ${other.name} along $axis")
        }
        assertEquals(0L, TracingWork.extremeSearches - before, "the ring searched for every turn to tell the faces apart")
    }

    // Whether the two faces' whole spans along [axis] overlap by no more than the tolerance, each longer than it.
    private fun apartBySpans(face: Face, other: Face, axis: Vec3): Boolean? {
        val a = face.spanAlong(axis) ?: return null
        val b = other.spanAlong(axis) ?: return null
        val tolerance = Tolerance.DEFAULT.linear
        return minOf(a.endInclusive, b.endInclusive) - maxOf(a.start, b.start) <= tolerance &&
            a.endInclusive - a.start > tolerance && b.endInclusive - b.start > tolerance
    }

    private companion object {
        const val SAMPLES = 64
    }
}
