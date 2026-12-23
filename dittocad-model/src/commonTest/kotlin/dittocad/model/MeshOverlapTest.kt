package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.model.evaluation.MeshOverlap
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether two placed meshes come near enough to take up the same space, from their triangles, never from samples. */
class MeshOverlapTest {
    private val near = 2 * CHORD

    private fun meshOf(size: Double, at: Vec3 = Vec3.ZERO): BodyMesh =
        Tessellator(CHORD).mesh(Solids.box(Vec3(size, size, size), "cube", Frame.WORLD.copy(origin = at)).orThrow()).orThrow()

    private val cube = meshOf(10.0)

    @Test
    fun meshesApartByMoreThanTheirTolerancesMayNotOverlap() {
        assertFalse(MeshOverlap.mayOverlap(cube, Transform.IDENTITY, cube, Transform.translation(Vec3(10.0 + 2 * near, 0.0, 0.0)), near))
    }

    /** A cube placed turned a quarter, within the meshes' tolerance of the other: near, though not touching. */
    @Test
    fun meshesTouchingOrCrossingMayOverlap() {
        assertTrue(MeshOverlap.mayOverlap(cube, Transform.IDENTITY, cube, Transform.translation(Vec3(10.0, 0.0, 0.0)), near), "flush")
        assertTrue(MeshOverlap.mayOverlap(cube, Transform.IDENTITY, cube, Transform.translation(Vec3(5.0, 5.0, 5.0)), near), "crossing")
        val turned = Transform.translation(Vec3(20.0 + near / 2, 0.0, 0.0)) after Transform.rotation(Vec3.Z, PI / 2, Vec3.ZERO)
        assertTrue(MeshOverlap.mayOverlap(cube, Transform.IDENTITY, cube, turned, near), "flush, the other placed turned")
    }

    @Test
    fun aMeshWhollyInsideTheOtherMayOverlapEitherWayRound() {
        val small = meshOf(2.0, Vec3(4.0, 4.0, 4.0))
        assertTrue(MeshOverlap.mayOverlap(cube, Transform.IDENTITY, small, Transform.IDENTITY, near))
        assertTrue(MeshOverlap.mayOverlap(small, Transform.IDENTITY, cube, Transform.IDENTITY, near))
    }

    @Test
    fun aPointDeepInBothIsProposedOnlyWhereTheyOverlap() {
        val (one, crossing, flush) = Triple(
            MeshOverlap.Placed(cube, Transform.IDENTITY),
            MeshOverlap.Placed(cube, Transform.translation(Vec3(5.0, 5.0, 5.0))),
            MeshOverlap.Placed(cube, Transform.translation(Vec3(10.0, 0.0, 0.0))),
        )
        val inBoth = { p: Vec3 -> p.x in 5.0..10.0 && p.y in 5.0..10.0 && p.z in 5.0..10.0 }
        assertTrue(MeshOverlap.provenDeep(one, crossing, CHORD, inBoth))
        assertFalse(MeshOverlap.provenDeep(one, flush, CHORD) { true }, "flush faces hold no point deep in both")
    }

    /**
     * Of two cubes face to face, the second slid along the face they share, the faces that come near are those at the
     * shared face: the first's far side and the second's are in no pair, and the shared faces are.
     */
    @Test
    fun facesNearAreThoseWhereTwoMeshesTouch() {
        val (one, other) = MeshOverlap.Placed(cube, Transform.IDENTITY) to
            MeshOverlap.Placed(cube, Transform.translation(Vec3(10.0, 2.0, 3.0)))
        val faces = cube.faces.map { it.face }
        val at = { x: Double -> faces.indexOfFirst { face -> face.bounds.let { it.minX == x && it.maxX == x } } }
        val pairs = MeshOverlap.facesNear(one, other, near).map { (it ushr Int.SIZE_BITS).toInt() to it.toInt() }
        assertTrue(at(10.0) to at(0.0) in pairs, "the shared faces")
        assertTrue(pairs.none { (mine, _) -> mine == at(0.0) }, "the first's far side")
        assertTrue(pairs.none { (_, theirs) -> theirs == at(10.0) }, "the second's far side")
    }

    /** A search's triangles keep no copy of the mesh's points: one number a triangle and one a face, however fine the mesh. */
    @Test
    fun aMeshsTrianglesAreReadFromItsOwnPointsNeverKeptAgain() {
        listOf(CHORD, CHORD / 16).forEach { chord ->
            val mesh = Tessellator(chord).mesh(Solids.cylinder(5.0, 12.0, "pin", Frame.WORLD).orThrow()).orThrow()
            val triangles = mesh.faces.sumOf { it.triangles.size } / 3
            assertEquals(triangles + mesh.faces.size, MeshOverlap.Triangles(mesh).numbersKept, "$triangles triangles")
        }
    }

    private companion object {
        const val CHORD = 0.02
    }
}
