package dittocad.kernel.mesh

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A moved mesh keeps nothing of its points once read: each number is worked out as it is read, and what reads them
 * keeps what it needs. Kept, the moved numbers of the RC buggy's placed parts held 41 MB at rest (2026-12-01). What is
 * read of them is what the points moved one by one are, number for number.
 */
class MovedPointsHeldJvmTest {
    private val rod = Solids.cylinder(RADIUS, HEIGHT, "rod").orThrow()
    private val mesh = Tessellator(CHORD).mesh(rod).orThrow()
    private val move = Transform.translation(Vec3(4.0, 5.0, 6.0)) after Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), TURN)
    private val moved = mesh.movedTo(rod.transformed(move), rod, move)

    @Test
    fun aMovedMeshReadKeepsNothing() {
        val at = moved.faces.indices.maxBy { moved.faces[it].positions.size }
        val (face, source) = moved.faces[at] to mesh.faces[at]
        assertTrue(face.positions.size > 1, "a face meshed")
        val apart = listOf(source.positions, source.normals, move)
        val unread = retainedBytes(face.positions, apart) + retainedBytes(face.normals, apart)
        face.positions.forEach { it }
        face.normals.forEach { it }
        assertEquals(unread, retainedBytes(face.positions, apart) + retainedBytes(face.normals, apart), "bytes kept once read")
    }

    @Test
    fun whatIsReadIsEachPointMoved() {
        moved.faces.zip(mesh.faces).forEach { (to, from) ->
            assertEquals(from.positions.map(move::point), to.positions.toList())
            assertEquals(from.normals.map(move::direction), to.normals.toList())
        }
        moved.edges.zip(mesh.edges).forEach { (to, from) -> assertEquals(from.points.map(move::point), to.points.toList()) }
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val CHORD = 0.01
        const val TURN = 0.7
    }
}
