package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RADIUS = 10.0
private const val CHORD = 0.02

/**
 * Faces of a cylinder that do not go round it, with holes, as a file's notched column brings them (report 382): every
 * hole is cut out of the mesh, whatever order the face lists its loops in and wherever on the cylinder they lie.
 */
class TrimmedRollMeshTest {
    private val axis = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
    private val cylinder = Cylinder(axis, RADIUS)

    /** The window of the cylinder from angle [u0] to [u1] and height [z0] to [z1]: a hole when [hole], else the face's outer loop. */
    private fun window(u0: Double, u1: Double, z0: Double, z1: Double, hole: Boolean): Loop {
        val corner = { u: Double, z: Double -> Vertex(Vec3(0.0, 0.0, z) + (axis.x * cos(u) + axis.y * sin(u)) * RADIUS) }
        val (a, b, c, d) = listOf(corner(u0, z0), corner(u1, z0), corner(u1, z1), corner(u0, z1))
        val arc = { z: Double, from: Vertex, to: Vertex ->
            Edge(Circle(Frame(Vec3(0.0, 0.0, z), axis.x, axis.y), RADIUS), u0, u1, from, to)
        }
        val ruling = { from: Vertex, to: Vertex -> Edge(Line(from.position, Vec3(0.0, 0.0, 1.0)), 0.0, z1 - z0, from, to) }
        val (bottom, right, top, left) = listOf(arc(z0, a, b), ruling(b, c), arc(z1, d, c), ruling(a, d))
        val outer = listOf(Coedge(bottom, true), Coedge(right, true), Coedge(top, false), Coedge(left, false))
        return Loop(if (hole) outer.reversed().map { Coedge(it.edge, !it.forward) } else outer)
    }

    private fun meshArea(mesh: FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { i ->
        val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
        ((b - a) cross (c - a)).length / 2.0
    }

    private fun assertCovers(loops: List<Loop>, what: String) {
        val face = Face(cylinder, true, loops, FaceName("roll"))
        val exact = face.area()
        val meshed = meshArea(Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single())
        // Flat triangles lie inside the cylinder: they cover a little less of it, by a share its chords' sag sets.
        assertTrue(meshed <= exact && meshed >= exact * (1.0 - 4.0 * CHORD / RADIUS), "$what: mesh area $meshed, the loops enclose $exact")
    }

    @Test
    fun aHoleListedBeforeTheOuterLoopThatStartsOnTheSeamIsCutOut() {
        val outer = window(0.0, PI, 0.0, 20.0, hole = false)
        val hole = window(PI / 3, 2 * PI / 3, 5.0, 15.0, hole = true)
        assertCovers(listOf(hole, outer), "hole first")
        assertCovers(listOf(outer, hole), "outer first")
    }

    @Test
    fun manyHolesInAnyOrderAreAllCutOut() {
        val outer = window(0.0, PI, 0.0, 40.0, hole = false)
        val holes = (0 until 8).map { window(PI / 3, 2 * PI / 3, 2.0 + it * 4.5, 4.5 + it * 4.5, hole = true) }
        assertCovers(holes + outer, "holes first")
        assertCovers(holes.take(4) + outer + holes.drop(4), "outer among them")
    }

    @Test
    fun aFaceAcrossTheSeamWithAHoleOnTheSeamIsCutOut() {
        val outer = window(-PI / 2, PI / 2, 0.0, 20.0, hole = false)
        val onSeam = window(-0.3, 0.3, 5.0, 15.0, hole = true)
        val beside = window(1.0, 1.4, 5.0, 15.0, hole = true)
        assertCovers(listOf(onSeam, beside, outer), "holes first")
        assertCovers(listOf(outer, beside, onSeam), "outer first")
    }
}
