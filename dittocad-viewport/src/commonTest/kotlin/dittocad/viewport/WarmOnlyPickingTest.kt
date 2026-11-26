package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A ray the pointer passing over asks bounds no body's faces and trees no face's triangles on the window's thread: a body
 * or face not made yet hides what lies past its box and is found as nothing, till warming has made it, counted in the
 * points bounded and triangles treed, never timed. After warming, it finds what any ray finds.
 */
class WarmOnlyPickingTest {
    private val grey = Rgb(202, 209, 238)

    private fun box(id: String, at: Vec3, size: Vec3) = Solids.box(size, id, Frame(at, Frame.WORLD.x, Frame.WORLD.y)).orThrow()
        .let { SceneBody(id, it, Tessellator().mesh(it).orThrow(), grey) }

    private fun round(id: String, at: Vec3) = Solids.cylinder(0.9, 1.2, id, Frame(at, Frame.WORLD.x, Frame.WORLD.y)).orThrow()
        .let { SceneBody(id, it, Tessellator(chordTolerance = 0.001).mesh(it).orThrow(), grey) }

    // A box low down and another above it, both under a ray straight down, of sizes of their own so neither's mesh is
    // the other's moved; and a round volume, whose faces want trees.
    private val scene = Scene(
        listOf(
            box("low", Vec3(0.0, 0.0, 0.0), Vec3(1.0, 1.0, 1.0)),
            box("high", Vec3(0.0, 0.0, 3.0), Vec3(1.0, 1.0, 1.5)),
            round("round", Vec3(4.0, 0.0, 0.0)),
        ),
    )
    private val down = Ray(Vec3(0.5, 0.5, 10.0), Vec3(0.0, 0.0, -1.0))

    @Test
    fun aBodyNotMadeYetHidesWhatLiesPastItsBoxAndIsBoundedByNone() {
        val picking = Picking(scene)
        // The low box made by a ray that meets it alone, from the side.
        assertEquals("low", picking.hitAt(Ray(Vec3(-5.0, 0.5, 0.5), Vec3(1.0, 0.0, 0.0)))?.first?.body)
        // Its six faces alone: the bodies beside it in the tree of bodies, whose own boxes the ray passes by, are not.
        assertEquals(SIDES, picking.treed.count, "faces bounded by a ray that meets one box")
        val treed = picking.treed.count
        assertNull(picking.hitAt(down, warmOnly = true), "the high box, not made, is not looked through to the low one")
        assertTrue(picking.meetsBefore(down, 20.0, warmOnly = true), "the high box, not made, hides what lies past it")
        assertFalse(picking.meetsBefore(down, 5.0, warmOnly = true), "nothing short of the high box's box")
        assertEquals(treed, picking.treed.count, "no face bounded, as each face bounded is put in a tree")
        assertEquals("high", picking.hitAt(down)?.first?.body, "a click makes it")
    }

    @Test
    fun aFaceWhoseTrianglesAreNotTreedHidesWhatLiesPastItsBox() {
        val picking = Picking(scene)
        val onRound = Ray(Vec3(4.0, 0.0, 10.0), Vec3(0.0, 0.0, -1.0))
        // Every body's faces bounded, as listing what a ray meets bounds them, its triangles treed by none.
        picking.hitsAlong(onRound)
        val before = picking.work.count
        assertNull(picking.hitAt(onRound, warmOnly = true), "a face whose triangles are not treed is found as nothing")
        assertTrue(picking.work.count - before < TRIANGLES, "${picking.work.count - before} steps: no face's triangles treed")
        assertEquals("round", picking.hitAt(onRound)?.first?.body)
    }

    @Test
    fun warmedARayFindsWhatAnyRayFinds() {
        val picking = Picking(scene)
        picking.warm { true }
        val random = Random(77)
        repeat(RAYS) {
            val origin = Vec3(random.nextDouble(-3.0, 8.0), random.nextDouble(-3.0, 4.0), random.nextDouble(6.0, 12.0))
            val target = Vec3(random.nextDouble(-1.0, 6.0), random.nextDouble(-1.0, 2.0), random.nextDouble(0.0, 4.0))
            val ray = Ray(origin, (target - origin).normalized())
            val before = picking.work.count
            assertEquals(picking.hitAt(ray), picking.hitAt(ray, warmOnly = true), "the ray from $origin to $target")
            assertTrue(picking.work.count - before < TRIANGLES * 2, "nothing made again")
        }
    }

    private companion object {
        const val RAYS = 200
        const val SIDES = 6L

        // Fewer steps than treeing a round face's triangles takes.
        const val TRIANGLES = 64
    }
}
