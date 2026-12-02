package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.PackedDirections
import dittocad.kernel.mesh.PackedPoints
import dittocad.kernel.mesh.SamePoints
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plane face's normals are the same at every corner of its mesh, and kept once, not once a corner: the RC buggy's
 * meshes kept 22 MB of normals at rest, most of them its plane faces' repeated.
 */
class SameNormalsTest {
    @Test
    fun aPlaneFacesNormalsAreKeptOnceAndReadAsEvery() {
        val body = Solids.cylinder(5.0, 12.0, "pin").orThrow()
        val mesh = Tessellator(0.01).mesh(body).orThrow()
        val planes = mesh.faces.filter { it.face.surface is Plane }
        assertTrue(planes.isNotEmpty() && planes.all { it.normals is SamePoints }, "each plane face's normals kept once")
        assertTrue(mesh.faces.filter { it.face.surface !is Plane }.none { it.normals is SamePoints }, "a round face's vary")
        for (face in planes) {
            val normal = (face.normals as SamePoints).point
            assertEquals(face.positions.size, face.normals.size, "one normal a corner, as read")
            for (index in face.normals.indices) {
                assertEquals(normal, face.normals[index])
                assertEquals(Vec3(face.normals.xAt(index), face.normals.yAt(index), face.normals.zAt(index)), normal)
            }
        }
    }

    /**
     * A round face's normals are kept in single precision, enough for a unit direction, and the edges' points as numbers,
     * not as vectors: kept so, each read is within single precision of the direction it was made with.
     */
    @Test
    fun aRoundFacesNormalsAndTheEdgesPointsAreKeptAsNumbers() {
        val body = Solids.cylinder(5.0, 12.0, "pin").orThrow()
        val mesh = Tessellator(0.01).mesh(body).orThrow()
        val round = mesh.faces.filter { it.face.surface !is Plane }
        assertTrue(round.isNotEmpty() && round.all { it.normals is PackedDirections }, "a round face's normals in single precision")
        assertTrue(mesh.edges.isNotEmpty() && mesh.edges.all { it.points is PackedPoints }, "the edges' points kept as numbers")
        for (face in round) {
            for (index in face.normals.indices) {
                val normal = face.normals[index]
                assertTrue(kotlin.math.abs(normal.length - 1.0) < SINGLE, "a unit normal, to single precision: $normal")
                val axis = Vec3(face.positions[index].x, face.positions[index].y, 0.0).normalized()
                assertTrue(normal.distanceTo(axis) < SINGLE, "the cylinder's normal at its corner: $normal against $axis")
            }
        }
    }

    private companion object {
        /** Single precision's step near one, twice over. */
        const val SINGLE = 2.4e-7
    }
}
