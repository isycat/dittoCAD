package dittocad.ui

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The most bounding faces for picking may allocate for each triangle of them, their boxes and the trees of them made,
 * before the JIT has compiled it, as each step of an edit bounds the faces it changed: about 1.3 times the 154 bytes
 * measured on 2026-11-24. Each node of a tree was made as boxed numbers in lists, and each triangle's box with a list of
 * its corners: 915 bytes a triangle.
 */
private const val TRIANGLE_BYTES = 200L

/** The sides of each prism: a face tree of that many faces. */
private const val SIDES = 96

/** Faces bounded for picking, as each step of an edit bounds those it changed, make little garbage for their trees. */
@Alone
class TreeGarbageTest {
    // Prisms of many sides, each side a face of few triangles, and round faces of many: trees of faces and of triangles.
    private val parts = (0 until 6).map { index ->
        val frame = Frame(Vec3(index * 25.0, 0.0, 0.0), Vec3.X, Vec3.Y)
        val round = Solids.cylinder(10.0, 30.0, "round $index", frame).orThrow()
        SceneBody("round $index", round, Tessellator(chordTolerance = 0.0005).mesh(round).orThrow(), Rgb(202, 209, 238))
    } + (0 until 6).map { index ->
        val frame = Frame(Vec3(index * 25.0, 40.0, 0.0), Vec3.X, Vec3.Y)
        val corners = (0 until SIDES).map { at -> Vec2(10 * cos(2 * PI * at / SIDES), 10 * sin(2 * PI * at / SIDES)) }
        val prism = Solids.extrude(Profile.polygon(corners), frame, 20.0, "prism $index").orThrow()
        SceneBody("prism $index", prism, Tessellator().mesh(prism).orThrow(), Rgb(202, 209, 238))
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    @Test
    fun boundingFacesMakesTheirTreesWithoutAnObjectForEachNumber() {
        val scene = Scene(parts)
        val triangles = parts.sumOf { body -> body.mesh.faces.sumOf { it.triangles.size / 3 } }
        // Not warmed: the window bounds an edit's faces before the JIT has compiled what bounds them.
        val before = allocated()
        Picking(scene).warm { true }
        val each = (allocated() - before) / triangles
        println("bounding allocates $each bytes a triangle, $triangles triangles")
        assertTrue(each <= TRIANGLE_BYTES, "bounding allocates $each bytes a triangle, over $TRIANGLE_BYTES")
    }
}
