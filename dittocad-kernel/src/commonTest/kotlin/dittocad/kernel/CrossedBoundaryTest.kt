package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals

/** A solid whose every edge is used as it should be, yet one face's boundary crosses itself, is not valid. */
class CrossedBoundaryTest {
    @Test
    fun aFlatFaceWhoseStraightEdgesCrossIsFound() {
        val cube = box(10.0, 10.0, 10.0)
        assertEquals(emptyList(), BodyCheck.findings(cube))
        val top = cube.faces.single { it.name == FaceName("box.top") }
        // The top's four corners taken in the order of a bow tie: its second and third swapped.
        val corners = top.loops.single().coedges.map { it.startVertex }
        val bow = listOf(corners[0], corners[2], corners[1], corners[3])
        val edges = bow.indices.map { i ->
            val (from, to) = bow[i] to bow[(i + 1) % bow.size]
            val line = Line(from.position, (to.position - from.position).normalized())
            Coedge(Edge(line, 0.0, from.position.distanceTo(to.position), from, to), true)
        }
        val crossed = Body(cube.faces.map { if (it === top) Face(top.surface, top.forward, listOf(Loop(edges)), top.name) else it })
        val found = BodyCheck.findings(crossed).map { it.message }
        assertEquals(true, "the boundary of box.top crosses itself" in found, "$found")
        assertEquals(Vec3(5.0, 5.0, 10.0).z, BodyCheck.findings(crossed).first { "crosses itself" in it.message }.at?.z)
    }
}
