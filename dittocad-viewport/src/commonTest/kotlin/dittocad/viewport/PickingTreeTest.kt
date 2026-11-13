package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ray finds the face it meets first by looking only at the faces near it, and finds the same face measuring every face
 * would: the one met nearest, the earlier in the scene where two are met as near.
 */
class PickingTreeTest {
    private val grey = Rgb(202, 209, 238)

    // A grid of boxes, touching and apart, so rays meet shared sides at the same distance too.
    private val scene = Scene(
        (0 until 8).flatMap { i ->
            (0 until 8).map { j ->
                val frame = Frame(Vec3(i * 1.0 + (if (j % 2 == 0) 0.0 else 0.4), j * 1.5, (i + j) % 3 * 0.5), Frame.WORLD.x, Frame.WORLD.y)
                val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i$j", frame).orThrow()
                SceneBody("b$i$j", box, Tessellator().mesh(box).orThrow(), grey)
            }
        } + (0 until 3).map { k ->
            // Round volumes, whose faces are many triangles each: a ray finds its triangle among them by their own tree.
            val frame = Frame(Vec3(1.5 + k * 2.5, 5.0, 1.0), Frame.WORLD.x, Frame.WORLD.y)
            val round = Solids.cylinder(0.9, 1.2, "c$k", frame).orThrow()
            SceneBody("c$k", round, Tessellator(chordTolerance = 0.001).mesh(round).orThrow(), grey)
        },
    )

    @Test
    fun aRayFindsWhatMeasuringEveryFaceFinds() {
        val picking = Picking(scene)
        val random = Random(361)
        repeat(400) {
            val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
            val target = Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5))
            val ray = Ray(origin, (target - origin).normalized())
            val everyFace = picking.hitsAlong(ray).firstOrNull()
            assertEquals(everyFace, picking.hitAt(ray), "the ray from $origin to $target")
        }
    }

    @Test
    fun whatHidesAPointIsWhatTheNearestHitSays() {
        val picking = Picking(scene)
        val random = Random(362)
        repeat(400) {
            val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
            val target = Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5))
            val ray = Ray(origin, (target - origin).normalized())
            val limit = (target - origin).length
            val nearest = picking.hitAt(ray)?.second ?: Double.POSITIVE_INFINITY
            assertEquals(nearest < limit, picking.meetsBefore(ray, limit), "the ray from $origin to $target")
        }
    }

    @Test
    fun aRayAfterWarmingMakesNoTreeOfTriangles() {
        // Down onto the round volumes, whose faces have trees of their own.
        val ray = Ray(Vec3(4.0, 5.0, 20.0), Vec3(0.0, 0.0, -1.0))
        val cold = Picking(scene)
        val coldBefore = cold.work.count
        val coldHit = cold.hitAt(ray)
        val coldWork = cold.work.count - coldBefore
        val warm = Picking(scene).also { it.warm { true } }
        val warmBefore = warm.work.count
        assertEquals(coldHit, warm.hitAt(ray), "the same face found")
        val warmWork = warm.work.count - warmBefore
        assertTrue(warmWork < coldWork, "warmed, the ray bounds no triangles: $warmWork against $coldWork")
    }

    @Test
    fun aRayLooksAtFarFewerPlacesThanThereAreFaces() {
        val picking = Picking(scene)
        val before = picking.work.count
        picking.hitAt(Ray(Vec3(3.2, 4.1, 20.0), Vec3(0.0, 0.0, -1.0)))
        val looked = picking.work.count - before
        assertTrue(looked < scene.faces.size / 2, "looked at $looked places for ${scene.faces.size} faces")
    }
}
