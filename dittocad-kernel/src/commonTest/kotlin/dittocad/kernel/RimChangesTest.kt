package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RimChanges
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.changedRims
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RimChangesTest {
    private val block = Solids.box(Vec3(20.0, 20.0, 20.0), "block").orThrow()
    private val top = FaceName("block.top")
    private val tolerance = Tolerance.DEFAULT
    private val blank = Solids.box(Vec3(8.0, 2.0, 12.0), "slot", Frame(Vec3(6.0, 2.0, 10.0), Vec3.X, Vec3.Y)).orThrow()

    private fun bevel(at: Vec3): Body {
        val edge = block.edges.single { it.midpoint.distanceTo(at) < tolerance.linear }
        return Blends.chamfer(block, listOf(edge), 5.0, "bevel").orThrow()
    }

    private fun cut(body: Body) = Booleans.subtract(body, blank).orThrow()

    private fun bevelFace(body: Body) = body.faces.single { it.name.value.startsWith("bevel[") }

    @Test
    fun aBlindPocketEdgeFollowsTheFlatExposedWhenTheBevelLeaves() {
        val before = cut(bevel(Vec3(10.0, 0.0, 20.0)))
        val after = cut(block)
        val old = bevelFace(before)
        val wall = before.facesBeside(old).single { absY(it, 2.0) }
        val changes = changedRims(before, after, old, tolerance)
        assertEquals(listOf(top), changes[wall.name])
        assertNull(changes[FaceName("absent")])
        val found = Blends.edgesBetween(after, wall.name, changes.getValue(wall.name).single()).single()
        val rounded = Blends.fillet(after, listOf(found), 0.5, "round").orThrow()
        assertTrue(BodyCheck.findings(rounded).isEmpty())
    }

    private fun absY(face: Face, y: Double) = face.edges.all { kotlin.math.abs(it.midpoint.y - y) < tolerance.linear }

    @Test
    fun aTrimThatHasClosedToAVertexHasNoEdgeToRound() {
        val before = bevel(Vec3(0.0, 0.0, 10.0))
        val old = bevelFace(before)
        val changes = changedRims(before, block, old, tolerance)
        assertTrue(assertNotNull(changes[top]).isEmpty())
        assertNull(changes[FaceName("absent")])
    }

    @Test
    fun onlyWallsThatTouchedTheRemovedFaceAreChecked() {
        val before = cut(bevel(Vec3(10.0, 0.0, 20.0)))
        val after = cut(block)
        val old = bevelFace(before)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap {
                val frame = Frame(Vec3(100.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", frame).orThrow().faces
            }
            val model = Body(before.faces + far)
            var seen = 0
            val rim = RimChanges(model, Body(after.faces + far), old, tolerance) { body, edge ->
                body.facesOn(edge).also { seen += it.size }
            }
            assertTrue(rim.paths().isNotEmpty())
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
