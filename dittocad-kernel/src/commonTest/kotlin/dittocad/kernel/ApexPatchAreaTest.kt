package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RULE_STEPS = 400

/**
 * A patch one side of whose net closes to a point, as a writer bounds the corner of a fillet: three edges, two along
 * the patch's sides up to the apex and one across, and no edge along the side the apex is, where u or v is anything.
 * Its area is the face's, not nothing (fifteen faces of a public RC buggy file measured nothing
 * and meshed a quarter of a square millimetre each).
 */
class ApexPatchAreaTest {
    private val a = Vertex(Vec3(0.0, 0.0, 0.0))
    private val b = Vertex(Vec3(3.0, 0.0, 0.0))
    private val c = Vertex(Vec3(1.0, 2.0, 1.0))

    private fun line(from: Vertex, to: Vertex) =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    private fun knots(degree: Int) = List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 }

    /** The face from a to b along [across], up to the apex c and back, on the patch of [net], facing its normal where [forward]. */
    private fun face(net: List<List<Vec3>>, degreeU: Int, forward: Boolean = true, across: Edge = line(a, b)): Face {
        val surface = BSplineSurface(degreeU, 1, knots(degreeU), knots(1), net)
        val loop = Loop(listOf(Coedge(across, true), Coedge(line(b, c), true), Coedge(line(c, a), true)))
        return Face(surface, forward, listOf(loop), FaceName("corner"))
    }

    /** The area of the whole patch [face] covers, by the midpoint rule over its parameters, a square of them. */
    private fun ruled(face: Face): Double {
        val step = 1.0 / RULE_STEPS
        return (0 until RULE_STEPS).sumOf { i ->
            (0 until RULE_STEPS).sumOf { j ->
                val (du, dv) = face.surface.derivatives(Vec2((i + 0.5) * step, (j + 0.5) * step))
                (du cross dv).length * step * step
            }
        }
    }

    @Test
    fun aTriangleOnAPatchClosedAtItsLastVMeasuresItsArea() {
        val face = face(listOf(listOf(a.position, c.position), listOf(b.position, c.position)), 1)
        val triangle = ((b.position - a.position) cross (c.position - a.position)).length / 2.0
        assertTrue(abs(face.area() - triangle) <= triangle * 1e-9, "the corner measures ${face.area()}, a triangle of $triangle")
    }

    @Test
    fun aTriangleOnAPatchClosedAtItsLastUMeasuresItsArea() {
        // Along v from a to b, along u up to the apex at c: the patch's normal is the other way round the loop.
        val face = face(listOf(listOf(a.position, b.position), listOf(c.position, c.position)), 1, forward = false)
        val triangle = ((b.position - a.position) cross (c.position - a.position)).length / 2.0
        assertTrue(abs(face.area() - triangle) <= triangle * 1e-9, "the corner measures ${face.area()}, a triangle of $triangle")
    }

    /** The corner whose side across from the apex bulges out of the plane of its three corners. */
    private fun bulging(): Face {
        val middle = (a.position + b.position) * 0.5 + Vec3(0.0, -0.5, 1.0)
        val across = Edge(BSplineCurve(2, knots(2), listOf(a.position, middle, b.position)), 0.0, 1.0, a, b)
        return face(listOf(listOf(a.position, c.position), listOf(middle, c.position), listOf(b.position, c.position)), 2, across = across)
    }

    @Test
    fun aBulgingCornerMeasuresWhatItsPatchCovers() {
        val face = bulging()
        val (area, ruled) = face.area() to ruled(face)
        assertTrue(abs(area - ruled) <= area * 1e-5, "the corner measures $area, its patch $ruled")
    }

    /**
     * The apex has no u of its own: taken as one point of the chart the face is meshed in, every triangle round it was
     * measured against the surface at a u that was not its own, and no mesh of a corner that bends came within any chord.
     */
    @Test
    fun aBulgingCornerMeshesWithinItsChord() {
        val face = bulging()
        listOf(0.05, 0.005).forEach { chord ->
            val mesh = Tessellator(chord).mesh(Body(listOf(face))).orThrow().faces.single()
            val meshed = (mesh.triangles.indices step 3).sumOf { i ->
                val (p, q, r) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
                ((q - p) cross (r - p)).length / 2.0
            }
            // Flat triangles lie inside a patch that bends one way and cover a little less of it, a share the chord sets.
            val area = face.area()
            assertTrue(meshed <= area && meshed >= area * (1 - chord), "within $chord mm the corner's mesh covers $meshed of $area")
        }
    }
}
