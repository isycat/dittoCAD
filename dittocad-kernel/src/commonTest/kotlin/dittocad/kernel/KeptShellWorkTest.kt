package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeptShellWorkTest {
    private val fit = Tolerance.DEFAULT
    private val size = Vec3(1.0, 1.0, 1.0)
    private val active = Solids.box(size, "active").orThrow()

    private fun stock(count: Int): Body {
        val others = (1..count).flatMap {
            Solids.box(size, "box$it", Frame.WORLD.copy(origin = Vec3.X * (3.0 * it))).orThrow().faces
        }
        return Body(active.faces + others)
    }

    private fun work(count: Int): Long {
        val from = stock(count)
        val a = active.faces.first()
        val b = active.faces.last()
        val named = Face(a.surface, a.forward, a.loops, FaceName("renamed"))
        val made = Face((b.surface as Plane).copy(), b.forward, b.loops, b.name)
        val changed = mapOf(a to listOf(named), b to listOf(made))
        val result = carriedWith(from, changed, emptyList()).first
        val before = listOf(from)
        val whole = Body(result.faces.toList())
        val expected = BodyCheck.newFindings(whole, before, fit)
        assertTrue(expected.isEmpty())
        assertEquals(expected, BodyCheck.newFindings(result, before, fit))
        val start = FaceReads.faces
        assertTrue(BodyCheck.soundSince(result, before, fit))
        return FaceReads.faces - start
    }

    @Test
    fun aSecondCheckFindsTheSameFreshFacesAmongUnchangedShells() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    @Test
    fun aShellWithNoRetainedFaceStillHasItsOrientationChecked() {
        val from = stock(1)
        val reversed = active.faces.associateWith { face ->
            listOf(Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name))
        }
        val result = carriedWith(from, reversed, emptyList()).first
        val before = listOf(from)
        val full = BodyCheck.newFindings(Body(result.faces.toList()), before, fit)
        assertTrue(full.any { it.message == "a shell is inside out" })
        assertEquals(full, BodyCheck.newFindings(result, before, fit))
    }
}
