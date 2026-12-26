package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of one rounded corner's rim alone narrows to a tip along the straight rim either side, the two ends each
 * other's mirror. Where rounding put the ball's radius at a tip a hair above nothing, that end was refused as needing
 * more points than a mesh may hold, and the view drew the solid with a hole there.
 */
class MirroredRunOutMeshTest {
    private val block = box(40.0, 40.0, 30.0)

    private fun uprights(radius: Double): Body =
        Blends.fillet(block, block.edges.filter { it.startVertex.position.z != it.endVertex.position.z }, radius, "u").orThrow()

    /** The rim's arc at each rounded corner of [body], above and below, filleted alone by [radius]. */
    private fun eachArcRounded(body: Body, radius: Double): List<Body> =
        body.edges.filter { it.curve is Circle }.map { Blends.fillet(body, listOf(it), radius, "f").orThrow() }

    private fun area(mesh: FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { t ->
        val (p, q, r) = (0..2).map { mesh.positions[mesh.triangles[t + it]] }
        ((q - p) cross (r - p)).length / 2
    }

    private fun assertMirrored(filleted: Body, case: String) {
        val mesh = Tessellator(0.02).mesh(filleted).orThrow()
        val ends = mesh.faces.filter { it.face.surface is Pipe }
        assertEquals(2, ends.size, "$case: an end along each side")
        val (one, other) = ends.map(::area)
        assertTrue(abs(one - other) < 5e-3 * one, "$case: the ends are $one and $other mm² as drawn")
    }

    @Test
    fun bothEndsOfAFilletRunningOutFromACornerAreDrawnAlike() {
        for ((upright, rim) in listOf(9.4828 to 5.9, 9.4828 to 6.0, 9.4828 to 6.3, 9.4828 to 8.0, 8.1059 to 6.0, 8.5296 to 6.0)) {
            val each = eachArcRounded(uprights(upright), rim)
            assertEquals(8, each.size, "every corner, above and below")
            each.forEachIndexed { at, filleted -> assertMirrored(filleted, "$rim on $upright, corner $at") }
        }
    }

    /** Along the longer side one end had room for a longer run than the other had along the shorter: 24.4 mm against 12.5. */
    @Test
    fun bothEndsRunAsFarWhereOneSideIsLonger() {
        val long = box(90.0, 60.0, 24.0)
        val rounded = Blends.fillet(long, long.edges.filter { it.startVertex.position.z != it.endVertex.position.z }, 8.0, "u").orThrow()
        for (rim in listOf(1.0, 3.0, 4.0, 5.0, 6.0, 7.0, 7.9, 8.0)) {
            eachArcRounded(rounded, rim).forEachIndexed { at, filleted -> assertMirrored(filleted, "$rim on 8, corner $at") }
        }
    }

    @Test
    fun theyAreInAPartTurnedAndMovedToo() {
        val placed = uprights(9.4828).transformed(Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.7, Vec3(5.0, 80.0, -3.0)))
        for (rim in listOf(5.9, 6.0, 8.0)) {
            eachArcRounded(placed, rim).forEachIndexed { at, filleted -> assertMirrored(filleted, "$rim turned, corner $at") }
        }
    }

    /**
     * A fillet as wide as the corner it runs from, along one side and round the corner: the next corner's arc is left no
     * length, and where rounding put its end just before its start it was taken for a whole circle and the run-out refused.
     */
    @Test
    fun aSideFilletedWithItsCornerRunsOutHoweverThePartIsTurned() {
        for (radius in listOf(3.0, 8.0)) {
            val uprights = slab.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
            val rounded = Blends.fillet(slab, uprights, radius, "u").orThrow()
            for (turn in listOf(0.0, 0.7, 1.9, 2.6)) {
                val placed = rounded.transformed(Transform.rotation(Vec3(3.0, 1.0, 2.0), turn, Vec3(1.0, 2.0, 0.5).normalized()))
                cornersWithASide(placed).forEachIndexed { at, picked ->
                    val made = Blends.fillet(placed, picked, radius, "f").orThrow()
                    assertEquals(1, made.faces.count { it.surface is Pipe }, "$radius turned $turn, corner $at: it runs out")
                    assertEquals(placed.faces.size + 3, made.faces.size, "$radius turned $turn, corner $at: with no end face")
                }
            }
        }
    }

    /** Each rounded corner's arc on [body] with either straight edge its rim runs on into. */
    private fun cornersWithASide(body: Body): List<List<Edge>> = body.edges.filter { it.curve is Circle }.flatMap { arc ->
        val flat = body.facesOn(arc).single { it.surface is Plane }
        listOf(arc.startVertex, arc.endVertex).map { end -> listOf(arc, flat.edges.single { it !== arc && it in body.edgesEnding(end) }) }
    }

    private val slab = box(40.0, 30.0, 20.0)
}
