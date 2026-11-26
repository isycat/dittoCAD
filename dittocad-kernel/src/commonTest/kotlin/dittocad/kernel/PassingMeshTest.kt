package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * While a hole is dragged over a plate of holes, each step's mesh is the one before it with the triangles round the hole
 * made again, at a cost that does not grow with the plate's holes: the plate's flat faces are the meshes made from
 * nothing, triangle for triangle ([dittocad.kernel.mesh.RestPatch]), and a side that bends is covered from the mesh
 * before it, which is not kept once the drag is over: that face is then meshed as from nothing.
 */
class PassingMeshTest {
    private val tessellator = Tessellator(CHORD)

    private fun hole(x: Double, y: Double, name: String, frame: Frame = Frame.WORLD): Body =
        Solids.cylinder(RADIUS, 3 * THICK, name, frame.copy(origin = frame.toWorld(Vec3(x, y, -THICK)))).orThrow()

    /** A plate of [across] rows of as many round holes, a pitch apart, lying in [frame]: square, or [wider] by that much. */
    private fun plate(across: Int, wider: Double = 0.0, frame: Frame = Frame.WORLD): Body {
        val side = PITCH * (across + 1)
        return (0 until across * across).fold(Solids.box(Vec3(side + wider, side, THICK), "plate", frame).orThrow()) { body, k ->
            Booleans.subtract(body, hole(PITCH * (1 + k % across), PITCH * (1 + k / across), "hole$k", frame)).orThrow()
        }
    }

    /** [plate] with one more hole, [step] millimetres each way from the middle of its first four towards the fourth. */
    private fun dragged(plate: Body, step: Int, frame: Frame = Frame.WORLD): Body =
        Booleans.subtract(plate, hole(BETWEEN + step, BETWEEN + step, "dragged", frame)).orThrow()

    /** A bore across a tube about z, [turn] round it and [height] up it, through both its sides. */
    private fun bore(turn: Double, height: Double, name: String): Body {
        val along = Vec3(cos(turn), sin(turn), 0.0)
        val frame = Frame(Vec3(0.0, 0.0, height) - along * (2 * TUBE), Vec3(-sin(turn), cos(turn), 0.0), Vec3(0.0, 0.0, 1.0))
        return Solids.cylinder(RADIUS, 4 * TUBE, name, frame).orThrow()
    }

    /** A round bar of [rows] rings of [ROUND] bores across it, a pitch apart. */
    private fun bar(rows: Int): Body =
        (0 until rows * ROUND).fold(Solids.cylinder(TUBE, PITCH * (rows + 1), "bar", Frame.WORLD).orThrow()) { body, k ->
            Booleans.subtract(body, bore(PI * (k % ROUND) / ROUND, PITCH * (1 + k / ROUND), "bore$k")).orThrow()
        }

    /** [bar] with one more bore, between its first, [step] millimetres further up it and as far round it. */
    private fun bored(bar: Body, step: Int): Body =
        Booleans.subtract(bar, bore(PI / ROUND / 2 + step / TUBE, PITCH * 1.5 + step, "dragged")).orThrow()

    /** Holds [passing] to cover the bar's side, which bends, as [fresh] does, within the tolerance of it. */
    private fun assertCoversTheSide(fresh: BodyMesh, passing: BodyMesh) {
        val (whole, patched) = listOf(fresh, passing).map { mesh -> mesh.faces.single { (it.face.surface as? Cylinder)?.radius == TUBE } }
        assertTrue(patched.passing, "the bar's side is patched")
        assertEquals(outline(whole), outline(patched), "the side is covered to the same outline")
        assertTrue(abs(area(whole) - area(patched)) <= area(whole) * NEAR, "the side is covered once: ${area(whole)}, ${area(patched)}")
        corners(patched).forEach { (a, b, c) ->
            assertTrue(
                ((b - a) cross (c - a)) dot patched.face.normalAt((a + b + c) / 3.0) > 0.0,
                "each triangle winds about its outward normal",
            )
            val strays = listOf((a + b + c) / 3.0, (a + b) / 2.0, (b + c) / 2.0, (c + a) / 2.0).maxOf {
                abs(patched.face.surface.signedDistance(it))
            }
            assertTrue(strays <= CHORD * ROOM, "a triangle strays $strays from the side")
        }
        assertEquals(patched.positions.size, patched.normals.size)
    }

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

    /** Holds each flat face of [patched] to be [fresh]'s, a mesh made from nothing, point for point, and a mesh at rest. */
    private fun assertFlatFacesFresh(fresh: BodyMesh, patched: BodyMesh, case: String) {
        fresh.faces.zip(patched.faces).filter { it.first.face.surface is Plane }.forEach { (whole, made) ->
            assertEquals(whole.positions, made.positions, "$case: ${whole.face.name} runs through the fresh mesh's points")
            assertTrue(whole.triangles.contentEquals(made.triangles), "$case: ${whole.face.name}'s triangles are the fresh mesh's")
            assertFalse(made.passing, "$case: ${whole.face.name}'s mesh is one at rest")
        }
    }

    @Test
    fun eachStepOfADragCoversTheFlatFacesExactlyFromTheMeshBeforeIt() {
        val plate = plate(FEW)
        val last = (1..STEPS).fold(tessellator.mesh(dragged(plate, 0)).orThrow()) { before, step ->
            val body = dragged(plate, step)
            val passing = tessellator.mesh(body, before, passing = true).orThrow()
            val fresh = tessellator.mesh(body).orThrow()
            assertCoversAlike(fresh, passing, body)
            assertFlatFacesFresh(fresh, passing, "step $step")
            passing
        }
        // The dragged hole's wall is the one before it carried along ([dittocad.kernel.mesh.carried]), and passes.
        val passingFaces = last.faces.filter { it.passing }.map { it.face }
        assertTrue(passingFaces.isNotEmpty(), "the dragged hole's wall carried along")
        assertTrue(
            passingFaces.all { it.surface is Cylinder && it.name.value.startsWith("dragged") },
            "no face of the plate passes but the dragged hole's wall: $passingFaces",
        )
    }

    @Test
    fun aPlateOffTheOriginAndAtATiltIsPatchedAsOneSquareToTheAxes() {
        val frame = Frame(Vec3(13.7, -4.1, 2.9), Vec3(2.0, 1.0, 2.0) / 3.0, Vec3(-2.0, 2.0, 1.0) / 3.0)
        val plate = plate(FEW, frame = frame)
        (1..STEPS).fold(tessellator.mesh(dragged(plate, 0, frame)).orThrow()) { before, step ->
            val body = dragged(plate, step, frame)
            val passing = tessellator.mesh(body, before, passing = true).orThrow()
            val fresh = tessellator.mesh(body).orThrow()
            assertCoversAlike(fresh, passing, body)
            assertFlatFacesFresh(fresh, passing, "the tilted plate's step $step")
            passing
        }
    }

    @Test
    fun eachStepOfADragOverASideThatBendsCoversItFromTheMeshBeforeIt() {
        val bar = bar(FEW)
        (1..STEPS).fold(tessellator.mesh(bored(bar, 0)).orThrow()) { before, step ->
            val body = bored(bar, step)
            val passing = tessellator.mesh(body, before, passing = true).orThrow()
            assertCoversTheSide(tessellator.mesh(body).orThrow(), passing)
            passing
        }
    }

    @Test
    fun aStepCostsABarOfManyBoresWhatItCostsABarOfFew() {
        val (few, many) = listOf(FEW, MANY).map { rows ->
            val bar = bar(rows)
            val before = tessellator.mesh(bored(bar, 0)).orThrow()
            val body = bored(bar, 1)
            val (fresh, whole) = counted { tessellator.mesh(body).orThrow() }
            val (passing, step) = counted { tessellator.mesh(body, before, passing = true).orThrow() }
            assertCoversTheSide(fresh, passing)
            step to whole
        }
        assertTrue(many.first <= few.first * LITTLE_MORE, "a step puts in ${few.first} points among few bores, ${many.first} among many")
        assertTrue(many.first * FAR_LESS <= many.second, "a step puts in ${many.first} points where the whole mesh has ${many.second}")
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

        /** The bar's radius, and how many bores go round it in a ring. */
        const val TUBE = 40.0
        const val ROUND = 4
        const val NEAR = 1e-4

        /** How far past the tolerance a triangle's middle or a side's may lie: the mesh is held to it where it measures. */
        const val ROOM = 1.5
    }
}
