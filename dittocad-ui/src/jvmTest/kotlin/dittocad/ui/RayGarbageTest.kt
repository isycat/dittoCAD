package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Picking
import dittocad.viewport.Ray
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** Rays cast. */
private const val RAYS = 400

/**
 * The most a ray may allocate, every triangle it tries included, before the JIT has compiled the search, as the window
 * casts its first rays after an edit: about 1.3 times the 2.7 KB measured on 2026-11-24, where each triangle tried made
 * five vectors and a ray 7 KB.
 */
private const val RAY_BYTES = 3_500L

/** A ray cast through the model, as placing sizes casts them every frame of a turn, makes little garbage. */
@Alone
class RayGarbageTest {
    private val parts = (0 until 6).map { index ->
        val round = Solids.cylinder(10.0, 30.0, "round $index", Frame(Vec3(index * 25.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        SceneBody("round $index", round, Tessellator(chordTolerance = 0.0005).mesh(round).orThrow(), Rgb(202, 209, 238))
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    @Test
    fun aRayTriesTrianglesWithoutMakingAnObjectForEach() {
        val picking = Picking(Scene(parts)).also { it.warm { true } }
        val random = Random(5)
        val rays = List(RAYS) {
            val origin = Vec3(random.nextDouble(-40.0, 160.0), random.nextDouble(-120.0, 120.0), random.nextDouble(-30.0, 120.0))
            val target = Vec3(random.nextDouble(-8.0, 133.0), random.nextDouble(-8.0, 8.0), random.nextDouble(0.0, 30.0))
            Ray(origin, (target - origin).normalized())
        }
        // Not warmed: the window's rays after an edit run before the JIT has compiled what they run.
        val before = allocated()
        val met = rays.count { picking.hitAt(it) != null }
        val each = (allocated() - before) / RAYS
        println("a ray allocates $each bytes; $met of $RAYS met a part")
        assertTrue(met > RAYS / 4, "only $met of $RAYS rays met a part")
        assertTrue(each <= RAY_BYTES, "a ray allocates $each bytes, over $RAY_BYTES")
    }
}
