package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class TessellatorTest {
    private val chord = 0.01

    private fun mesh(body: Body): BodyMesh = Tessellator(chord).mesh(body).orThrow()

    private fun area(mesh: BodyMesh): Double = mesh.faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
            ((b - a) cross (c - a)).length / 2
        }
    }

    /** Volume by the divergence theorem over the triangles: positive only if every triangle faces outward. */
    private fun volume(mesh: BodyMesh): Double = mesh.faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
            (a dot (b cross c)) / 6
        }
    }

    /** Every edge's points appear in the meshes of the faces on both sides of it, so no crack opens between them. */
    private fun assertWatertight(mesh: BodyMesh) {
        for (polyline in mesh.edges) {
            val owners = mesh.faces.filter { polyline.edge in it.face.edges }
            for (owner in owners) {
                for (point in polyline.points) {
                    assertTrue(
                        owner.positions.any { it.distanceTo(point) < 1e-9 },
                        "${owner.face.name} lacks an edge point $point",
                    )
                }
            }
        }
    }

    private fun assertFaithful(body: Body) {
        val mesh = mesh(body)
        assertWatertight(mesh)
        val exact = MassProperties.of(body)
        assertTrue(abs(area(mesh) - exact.area) / exact.area < 2e-3, "area ${area(mesh)} against ${exact.area}")
        assertTrue(
            abs(volume(mesh) - exact.volume) / exact.volume < 2e-3,
            "volume ${volume(mesh)} against ${exact.volume}",
        )
    }

    @Test
    fun aBoxMeshesExactly() {
        val mesh = mesh(box(10.0, 20.0, 30.0))
        assertNear(2 * (200.0 + 600.0 + 300.0), area(mesh))
        assertNear(6000.0, volume(mesh))
        assertTrue(mesh.faces.all { it.triangles.size == 6 })
    }

    @Test
    fun aCylinderMeshesWithinTolerance() = assertFaithful(cylinder(15.0, 40.0))

    @Test
    fun aDrilledPlateMeshesWithinTolerance() {
        val plate = box(60.0, 40.0, 20.0)
        val drill = cylinder(6.0, 40.0, Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y), "drill")
        assertFaithful(Booleans.subtract(plate, drill).orThrow())
    }

    /**
     * A cylinder joined over each upright edge of a box and taller or deeper than it: its side keeps a ring that comes
     * back to where it started along a ruling, so one point of that ring lies a whole period from its start.
     */
    @Test
    fun aCylinderJoinedOverABoxsUprightEdgeMeshesWithinTolerance() {
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(70.0, 0.0, 0.0), Vec3(70.0, 40.0, 0.0), Vec3(0.0, 40.0, 0.0))
        val spans = listOf(0.0 to 30.0, -10.0 to 20.0, -10.0 to 30.0)
        corners.forEach { corner ->
            spans.forEach { (bottom, top) ->
                val tool = cylinder(10.0, top - bottom, Frame(corner + Vec3(0.0, 0.0, bottom), Vec3.X, Vec3.Y))
                val joined = Booleans.union(box(70.0, 40.0, 20.0), tool).orThrow()
                val quarterInside = PI * 10.0 * 10.0 / 4 * 20.0
                assertNear(70.0 * 40.0 * 20.0 + PI * 10.0 * 10.0 * (top - bottom) - quarterInside, MassProperties.of(joined).volume)
                assertFaithful(joined)
            }
        }
    }

    @Test
    fun aCylinderNotchedByABoxMeshesWithinTolerance() {
        val notched = Booleans.subtract(
            cylinder(10.0, 30.0),
            box(8.0, 8.0, 10.0, Vec3(4.0, -4.0, 10.0), "notch"),
        ).orThrow()
        assertFaithful(notched)
    }
}
