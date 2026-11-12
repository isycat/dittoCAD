package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The least distance between two picked faces, found on their exact geometry from where their meshes are nearest (report 371). */
class NearestFacesTest {
    private val chord = 0.05

    private fun mesh(body: dittocad.kernel.topology.Body): BodyMesh = Tessellator(chord).mesh(body).orThrow()

    private fun BodyMesh.side(): FaceMesh = faces.first { it.face.surface is Cylinder }

    private fun BodyMesh.flat(normal: Vec3): FaceMesh = faces.first { mesh ->
        (mesh.face.surface as? Plane)?.let { mesh.face.normalAt(mesh.positions.first()).distanceTo(normal) < 1e-9 } == true
    }

    @Test
    fun coaxialCylindersAreTheirRadiiApartExactly() {
        val inner = mesh(Solids.cylinder(5.0, 10.0, "inner").orThrow()).side()
        val outer = mesh(Solids.cylinder(8.0, 10.0, "outer").orThrow()).side()
        val nearest = nearestOf(inner, outer, chord)
        assertTrue(nearest.exact, "found on the exact cylinders: $nearest")
        assertEquals(3.0, nearest.distance, 1e-9)
        assertEquals(3.0, nearest.from.distanceTo(nearest.to), 1e-9)
    }

    @Test
    fun aCylinderAndABlockAreNearestAtTheBlocksCornerEdge() {
        val rod = mesh(Solids.cylinder(5.0, 10.0, "rod").orThrow()).side()
        val block = mesh(Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(9.0, 4.0, 0.0), Vec3.X, Vec3.Y)).orThrow())
        val nearest = nearestOf(rod, block.flat(-Vec3.X), chord)
        assertTrue(nearest.exact, "settled on the face's edge: $nearest")
        assertEquals(sqrt(97.0) - 5.0, nearest.distance, 1e-9)
        assertEquals(0.0, abs(nearest.to.x - 9.0) + abs(nearest.to.y - 4.0), 1e-9, "at the block's corner edge")
    }

    @Test
    fun facingBlocksAreTheGapApartAndFacesThatMeetAreNone() {
        val a = mesh(Solids.box(Vec3(10.0, 10.0, 10.0), "a").orThrow())
        val b = mesh(Solids.box(Vec3(10.0, 10.0, 10.0), "b", Frame(Vec3(17.0, 3.0, 0.0), Vec3.X, Vec3.Y)).orThrow())
        val gap = nearestOf(a.flat(Vec3.X), b.flat(-Vec3.X), chord)
        assertTrue(gap.exact)
        assertEquals(7.0, gap.distance, 1e-12)
        val corner = nearestOf(a.flat(Vec3.X), a.flat(Vec3.Z), chord)
        assertEquals(0.0, corner.distance, 1e-12, "faces sharing an edge touch")
    }
}
