package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A Boolean gives back the faces it does not cut as the very same faces, and their edges as the very same edges: what
 * is worked out of a face and kept with it, its bounds, its area, what the check found of it, its mesh, then holds for
 * the result, and a small cut in a large solid costs what it changes. Every face was made anew by every Boolean, and
 * each step of a drag on a file's solid of 456 faces measured and checked them all again (regression case 381).
 */
class SameFacesTest {
    private val tolerance = Tolerance.DEFAULT

    private fun same(made: Body, from: Body): List<Face> = made.faces.filter { face -> from.faces.any { it === face } }

    /** A blind hole bored into a block's top cuts the top alone: the other five faces are the block's own. */
    @Test
    fun aCutGivesBackTheFacesItDoesNotCut() {
        val block = box(40.0, 30.0, 20.0)
        val hole = cylinder(3.0, 12.0, Frame(Vec3(20.0, 15.0, 10.0), Vec3.X, Vec3.Y), "hole")
        val made = Booleans.subtract(block, hole).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made, tolerance).map { it.message })
        val kept = same(made, block)
        assertEquals(5, kept.size, "every face but the top: ${kept.map { it.name }}")
        assertTrue(kept.none { it.name.value == "box.top" }, "the top is cut, and made anew")
        val edges = block.edges.toSet()
        assertTrue(kept.all { face -> face.edges.all { it in edges } }, "their edges are the block's own")
        assertNear(40.0 * 30.0 * 20.0 - kotlin.math.PI * 9.0 * 10.0, checkedProperties(made).volume, what = "the block less the hole")
    }

    /** A second cut gives back the first one's faces too: a hole's wall made by one Boolean comes through the next unchanged. */
    @Test
    fun aSecondCutGivesBackWhatTheFirstMade() {
        val block = box(40.0, 30.0, 20.0)
        val first = Booleans.subtract(block, cylinder(3.0, 12.0, Frame(Vec3(10.0, 15.0, 10.0), Vec3.X, Vec3.Y), "one")).orThrow()
        val second = Booleans.subtract(first, cylinder(3.0, 12.0, Frame(Vec3(30.0, 15.0, 10.0), Vec3.X, Vec3.Y), "two")).orThrow()
        val kept = same(second, first)
        assertTrue(kept.any { it.surface is Cylinder }, "the first hole's wall: ${kept.map { it.name }}")
        assertEquals(first.faces.size - 1, kept.size, "every face of the first but the top: ${kept.map { it.name }}")
    }

    /** A boss added on top joins the top alone. */
    @Test
    fun aJoinGivesBackTheFacesItDoesNotMeet() {
        val block = box(40.0, 30.0, 20.0)
        val boss = box(10.0, 10.0, 5.0, Vec3(15.0, 10.0, 20.0), "boss")
        val made = Booleans.union(block, boss).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made, tolerance).map { it.message })
        assertEquals(5, same(made, block).size, "every face of the block but its top")
        assertEquals(5, same(made, boss).size, "every face of the boss but its foot")
    }
}
