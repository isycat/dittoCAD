package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * While a hole is dragged over a plate of holes, each step's mesh is the one before it with the triangles round the hole
 * made again: the plate's flat faces are covered exactly, through the same points of their boundaries as a mesh made
 * from nothing, at a cost that does not grow with the plate's holes. No such mesh is kept once the drag is over: the
 * faces are then meshed as from nothing.
 */
class PassingMeshTest {
    private val tessellator = Tessellator(CHORD)

    private fun hole(x: Double, y: Double, name: String): Body =
        Solids.cylinder(RADIUS, 3 * THICK, name, Frame.WORLD.copy(origin = Vec3(x, y, -THICK))).orThrow()

    /** A plate of [across] rows of as many round holes, a pitch apart: square, or [wider] by that much. */
    private fun plate(across: Int, wider: Double = 0.0): Body {
        val side = PITCH * (across + 1)
        return (0 until across * across).fold(Solids.box(Vec3(side + wider, side, THICK), "plate", Frame.WORLD).orThrow()) { body, k ->
            Booleans.subtract(body, hole(PITCH * (1 + k % across), PITCH * (1 + k / across), "hole$k")).orThrow()
        }
    }

    /** [plate] with one more hole, [step] millimetres each way from the middle of its first four towards the fourth. */
    private fun dragged(plate: Body, step: Int): Body = Booleans.subtract(plate, hole(BETWEEN + step, BETWEEN + step, "dragged")).orThrow()

    /** What [work] gives, with the points it put into triangulations. */
    private fun <T> counted(work: () -> T): Pair<T, Long> = MeshWork.points.let { before -> work() to MeshWork.points - before }

    private fun corners(mesh: FaceMesh) = mesh.triangles.toList().chunked(TRIANGLE).map { triangle -> triangle.map(mesh.positions::get) }

    private fun area(mesh: FaceMesh): Double = corners(mesh).sumOf { (a, b, c) -> ((b - a) cross (c - a)).length / 2 }

    /** The sides one triangle of [mesh] alone has, each as its two ends: the outline of what the triangles cover. */
    private fun outline(mesh: FaceMesh): Set<Set<Vec3>> = corners(mesh)
        .flatMap { (a, b, c) -> listOf(setOf(a, b), setOf(b, c), setOf(c, a)) }
        .groupingBy { it }.eachCount().filterValues { it == 1 }.keys

    /** Holds [passing] to cover each flat face of [body] as [fresh], a mesh made from nothing, does. */
    private fun assertCoversAlike(fresh: BodyMesh, passing: BodyMesh, body: Body) {
        assertEquals(body.faces, passing.faces.map { it.face }, "a mesh of each of the body's own faces")
        fresh.faces.zip(passing.faces).filter { it.first.face.surface is Plane }.forEach { (whole, patched) ->
            val name = whole.face.name
            assertEquals(whole.positions.toSet(), patched.positions.toSet(), "$name runs through the same points")
            assertEquals(outline(whole), outline(patched), "$name is covered to the same outline")
            assertTrue(abs(area(whole) - area(patched)) <= area(whole) * CLOSE, "$name is covered once: ${area(whole)}, ${area(patched)}")
            val outward = corners(patched).all { (a, b, c) -> ((b - a) cross (c - a)) dot patched.face.normalAt(a) > 0.0 }
            assertTrue(outward, "each triangle of $name winds about its outward normal")
        }
    }

    @Test
    fun eachStepOfADragCoversTheFlatFacesExactlyFromTheMeshBeforeIt() {
        val plate = plate(FEW)
        val last = (1..STEPS).fold(tessellator.mesh(dragged(plate, 0)).orThrow()) { before, step ->
            val body = dragged(plate, step)
            val passing = tessellator.mesh(body, before, passing = true).orThrow()
            assertCoversAlike(tessellator.mesh(body).orThrow(), passing, body)
            assertEquals(2, passing.faces.count { it.passing }, "the plate's two flat faces are patched at step $step, no other")
            passing
        }
        assertTrue(last.passing)
    }

    @Test
    fun aStepCostsAPlateOfManyHolesWhatItCostsAPlateOfFew() {
        val (few, many) = listOf(FEW, MANY).map { across ->
            val plate = plate(across)
            val before = tessellator.mesh(dragged(plate, 0)).orThrow()
            val body = dragged(plate, 1)
            val (fresh, whole) = counted { tessellator.mesh(body).orThrow() }
            val (passing, step) = counted { tessellator.mesh(body, before, passing = true).orThrow() }
            assertCoversAlike(fresh, passing, body)
            step to whole
        }
        assertTrue(many.first <= few.first * LITTLE_MORE, "a step puts in ${few.first} points among few holes, ${many.first} among many")
        assertTrue(many.first * FAR_LESS <= many.second, "a step puts in ${many.first} points where the whole mesh has ${many.second}")
    }

    @Test
    fun onceTheDragIsOverTheFacesAreMeshedAsFromNothing() {
        val plate = plate(FEW)
        val body = dragged(plate, 1)
        val passing = tessellator.mesh(body, tessellator.mesh(dragged(plate, 0)).orThrow(), passing = true).orThrow()
        val settled = tessellator.mesh(body, passing).orThrow()
        val fresh = tessellator.mesh(body).orThrow()
        assertFalse(settled.passing, "no face keeps a mesh the drag patched")
        fresh.faces.zip(settled.faces).forEach { (whole, kept) ->
            assertEquals(whole.positions, kept.positions, "${whole.face.name} is meshed as from nothing")
            assertTrue(whole.triangles.contentEquals(kept.triangles), "${whole.face.name}'s triangles")
        }
        val wall = body.faces.first { it.surface !is Plane }
        assertTrue(
            settled.faces.single { it.face === wall }.positions === passing.faces.single { it.face === wall }.positions,
            "a face the drag's step meshed whole keeps that mesh",
        )
    }

    @Test
    fun aFaceChangedAllOverIsMeshedWhole() {
        val before = tessellator.mesh(plate(FEW)).orThrow()
        val wider = plate(FEW, PITCH)
        val passing = tessellator.mesh(wider, before, passing = true).orThrow()
        val fresh = tessellator.mesh(wider).orThrow()
        assertFalse(passing.passing, "a plate made wider is not patched")
        assertEquals(fresh.faces.map { it.positions }, passing.faces.map { it.positions })
    }

    private companion object {
        const val CHORD = 0.01
        const val RADIUS = 3.0
        const val THICK = 5.0
        const val PITCH = 20.0

        /** The middle of the first four holes. */
        const val BETWEEN = PITCH * 1.5
        const val FEW = 4
        const val MANY = 8
        const val STEPS = 5
        const val TRIANGLE = 3
        const val CLOSE = 1e-12
        const val LITTLE_MORE = 2
        const val FAR_LESS = 4
    }
}
