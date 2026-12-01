package dittocad.kernel.mesh

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.retainedBytes
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face's mesh keeps its points, its normals and its places in the chart it was made in as their numbers: kept as
 * vectors, a point took 44 bytes for its 24 of numbers and a place 36 for its 16, 1.6 million points, as many normals
 * and 0.8 million places of the RC buggy's meshes at rest (2026-12-01).
 */
class FaceMeshHeldJvmTest {
    private val rod = Solids.cylinder(RADIUS, HEIGHT, "rod").orThrow()
    private val mesh = Tessellator(CHORD).mesh(rod).orThrow()
    private val face = mesh.faces.maxBy { it.positions.size }

    @Test
    fun aFaceMeshKeepsItsPointsAndNormalsAsNumbers() {
        val points = face.positions.size
        assertTrue(points > 1, "a face meshed")
        val held = retainedBytes(face.positions) + retainedBytes(face.normals)
        val numbers = 2L * points * AXES * Double.SIZE_BYTES
        assertTrue(held <= numbers + 2 * WRAPPED, "$held bytes kept for $points points and normals, $numbers of them numbers")
    }

    @Test
    fun aFaceMeshKeepsItsChartPlacesAsNumbers() {
        val places = checkNotNull(face.laid) { "the face's mesh keeps how it lies in its chart" }.places
        val held = retainedBytes(places)
        val numbers = places.size.toLong() * 2 * Double.SIZE_BYTES
        assertTrue(held <= numbers + WRAPPED, "$held bytes kept for ${places.size} places, $numbers of them numbers")
    }

    @Test
    fun howAMeshLiesInItsChartKeepsNoPlacesButItsNumbers() {
        val laid = checkNotNull(face.laid) { "the face's mesh keeps how it lies in its chart" }
        val held = retainedBytes(laid, listOf(laid.chart, laid.loops))
        val numbers = retainedBytes(laid.places) + (laid.feet?.let(::retainedBytes) ?: 0L)
        assertTrue(held <= numbers + LAID, "$held bytes kept by how the mesh lies, $numbers of them its places' and feet's")
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val CHORD = 0.01
        const val AXES = 3

        /** A list's own object and its array's header. */
        const val WRAPPED = 32L

        /** How a mesh lies in its chart: its own object, its fields and the middle of its run. */
        const val LAID = 48L
    }
}
