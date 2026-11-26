package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A flat face whose loops an edit changed is meshed at rest round those loops alone, and the mesh is the one made from
 * nothing, point for point and triangle for triangle: moving a round plate's wall out triangulates again the plate's
 * top and bottom along the rim, not round every hole. So is a face that bends, where a mesh of its boundary alone keeps
 * to it, as a round wall's runs along its straight lines: a bore through half a drum made wider meshes the drum's side
 * again round the bore.
 */
class RestPatchTest {
    private val tessellator = Tessellator(0.01)

    private fun plate(holes: Int): Body {
        val side = sqrt(holes.toDouble()).toInt()
        return Solids.extrude(
            Profile(
                ProfileLoop.Round(Vec2(0.0, 0.0), PLATE),
                (0 until holes).map {
                    ProfileLoop.Round(
                        Vec2(-HOLE_SPAN / 2 + (it % side) * HOLE_SPAN / side, -HOLE_SPAN / 2 + (it / side) * HOLE_SPAN / side),
                        1.0,
                    )
                },
            ),
            Frame.WORLD,
            10.0,
            "plate",
        ).orThrow()
    }

    private fun assertFresh(body: Body, kept: BodyMesh, case: String) {
        val fresh = tessellator.mesh(body).orThrow()
        assertEquals(fresh.faces.map { it.face.name }, kept.faces.map { it.face.name }, case)
        fresh.faces.zip(kept.faces).forEach { (a, b) ->
            assertEquals(a.positions, b.positions, "$case: ${a.face.name}'s points are those of a mesh from nothing")
            assertEquals(a.normals, b.normals, "$case: ${a.face.name}'s normals")
            assertTrue(a.triangles.contentEquals(b.triangles), "$case: ${a.face.name}'s triangles are those of a mesh from nothing")
            assertFalse(b.passing, "$case: ${a.face.name}'s mesh is one at rest")
        }
    }

    @Test
    fun aRoundPlatesWallMovedOutMeshesItsTopAndBottomRoundTheRimAlone() {
        val put = listOf(HOLES, 4 * HOLES).map { holes ->
            val plate = plate(holes)
            val wall = plate.faces.first { (it.surface as? Cylinder)?.radius == PLATE }.name
            val before = tessellator.mesh(Shells.moveFace(plate, wall, 0.1).orThrow()).orThrow()
            val moved = Shells.moveFace(plate, wall, 0.2).orThrow()
            val start = MeshWork.points
            val kept = tessellator.mesh(moved, before).orThrow()
            val put = MeshWork.points - start
            assertFresh(moved, kept, "$holes holes")
            val flat = kept.faces.filter { it.face.surface is Plane }.sumOf { it.positions.size }
            put to flat
        }
        val (few, many) = put
        // Four times the holes are three times the flat faces' points; the points put stay those round the rim.
        assertTrue(many.second > 2 * few.second, "the plate of more holes has more points on its flat faces: $put")
        assertTrue(many.first < few.first * 3 / 2, "the points put are the rim's, not the holes': $put")
    }

    @Test
    fun aHoleMadeWiderOrNarrowerMeshesAtRestAsFromNothing() {
        val plate = plate(HOLES)
        val holes = plate.faces.filter { (it.surface as? Cylinder)?.radius == 1.0 }.map { it.name }
        val wall = plate.faces.first { (it.surface as? Cylinder)?.radius == PLATE }.name
        val random = Random(SEED)
        var body = plate
        var mesh = tessellator.mesh(body).orThrow()
        var outer = 0.0
        val sizes = holes.associateWith { 0.0 }.toMutableMap()
        repeat(STEPS) { step ->
            val (face, by) = if (random.nextInt(4) == 0) {
                val by = random.nextDouble(-0.4, 0.4).coerceIn(-outer - 1.0, 2.0)
                outer += by
                wall to by
            } else {
                val hole = holes[random.nextInt(holes.size)]
                val by = random.nextDouble(-0.3, 0.3).coerceIn(-0.6 - sizes.getValue(hole), 0.6 - sizes.getValue(hole))
                sizes[hole] = sizes.getValue(hole) + by
                hole to by
            }
            body = Shells.moveFace(body, face, by).orThrow()
            mesh = tessellator.mesh(body, mesh).orThrow()
            assertFresh(body, mesh, "step $step, $face moved $by")
        }
    }

    @Test
    fun aBoreThroughHalfADrumMadeWiderOrNarrowerMeshesTheDrumsSideRoundTheBore() {
        val drum = Solids.cylinder(DRUM, 2 * DRUM, "drum", Frame.WORLD).orThrow()
        val cut = Solids.box(
            Vec3(3 * DRUM, 3 * DRUM, 4 * DRUM),
            "cut",
            Frame.WORLD.copy(origin = Vec3(-1.5 * DRUM, -3 * DRUM, -DRUM)),
        ).orThrow()
        val bore = Solids.cylinder(BORE, 2 * DRUM, "bore", Frame(Vec3(0.0, -BORE, DRUM), Vec3.Z, Vec3.X)).orThrow()
        val bored = Booleans.subtract(Booleans.subtract(drum, cut).orThrow(), bore).orThrow()
        val wall = bored.faces.first { (it.surface as? Cylinder)?.radius == BORE }.name
        val random = Random(SEED)
        var body = bored
        var mesh = tessellator.mesh(body).orThrow()
        var grown = 0.0
        var put = 0L
        var fresh = 0L
        repeat(STEPS) { step ->
            val by = random.nextDouble(-0.8, 0.8).coerceIn(-1.5 - grown, 3.0 - grown)
            grown += by
            body = Shells.moveFace(body, wall, by).orThrow()
            val start = MeshWork.points
            mesh = tessellator.mesh(body, mesh).orThrow()
            put += MeshWork.points - start
            fresh -= MeshWork.points
            assertFresh(body, mesh, "step $step, the bore moved $by")
            fresh += MeshWork.points
        }
        // The bore's own wall is a new surface at each step and is meshed whole; the drum's side and the cut are patched.
        assertTrue(put * 3 < fresh * 2, "the steps put in $put points where meshes from nothing put in $fresh")
    }

    private companion object {
        const val DRUM = 20.0
        const val BORE = 3.0
        const val PLATE = 90.0
        const val HOLE_SPAN = 100.0
        const val HOLES = 16
        const val STEPS = 12
        const val SEED = 7
    }
}
