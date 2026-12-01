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
 * A moved mesh, once read, keeps its points as their numbers, no more than three of them a point: kept as vectors they
 * took 44 bytes a point for their 24 of numbers, 1.9 million points of the RC buggy's placed parts at rest (2026-12-01).
 * What is read of them is what the points moved one by one are, number for number.
 */
class MovedPointsHeldJvmTest {
    private val rod = Solids.cylinder(RADIUS, HEIGHT, "rod").orThrow()
    private val mesh = Tessellator(CHORD).mesh(rod).orThrow()
    private val move = Transform.translation(Vec3(4.0, 5.0, 6.0)) after Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), TURN)
    private val moved = mesh.movedTo(rod.transformed(move), rod, move)

    @Test
    fun aMovedMeshReadKeepsThreeNumbersAPoint() {
        val at = moved.faces.indices.maxBy { moved.faces[it].positions.size }
        val (face, source) = moved.faces[at] to mesh.faces[at]
        val points = face.positions.size
        assertTrue(points > 1, "a face meshed")
        val apart = listOf(source.positions, source.normals, move)
        // What a moved list holds besides its points: itself, read nowhere yet.
        val unread = retainedBytes(face.positions, apart) + retainedBytes(face.normals, apart)
        face.positions.forEach { it }
        face.normals.forEach { it }
        val held = retainedBytes(face.positions, apart) + retainedBytes(face.normals, apart) - unread
        val numbers = 2L * points * AXES * Double.SIZE_BYTES
        assertTrue(held <= numbers + 2 * ARRAY_HEADER, "$held bytes kept for $points points and normals, $numbers of them numbers")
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
        const val AXES = 3
        const val ARRAY_HEADER = 16L
    }
}
