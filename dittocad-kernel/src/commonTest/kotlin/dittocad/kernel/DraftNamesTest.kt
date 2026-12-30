package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.calledAsBefore
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftNamesTest {
    @Test
    fun onlyNewFacesCanRecoverTheNamesOfTheDraftedPlaneAndItsSide() {
        val box = Solids.box(Vec3(2.0, 2.0, 2.0), "bar").orThrow()
        val top = assertNotNull(box.faceCalled(FaceName("bar.top")))
        val side = box.facesBeside(top).first()
        val counts = listOf(10, 1_000).map { count ->
            val rest = (1..count).flatMap { i ->
                val base = Frame(Vec3(10.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(2.0, 2.0, 2.0), "bar.top.$i", base).orThrow().faces
            }
            val stock = Body(box.faces + rest)
            val changed = listOf(top, side).associateWith { face ->
                val name = FaceName("bar.top.tool." + face.name.value)
                listOf(Face(face.surface, face.forward, face.loops, name))
            }
            val cut = carriedBody(stock, changed, emptyList())
            val before = FaceReads.faces
            val result = cut.calledAsBefore(stock, top, top.surface, Tolerance.DEFAULT)
            val renamed = result.facesSince(stock)
            val read = FaceReads.faces - before
            assertTrue(read > 0L)
            assertEquals(changed.keys.map { it.name }.toSet(), renamed.map { it.name }.toSet())
            assertEquals(stock.faces.map { it.name }, result.faces.map { it.name })
            assertSame(rest.last(), result.faceCalled(rest.last().name))
            for ((old, made) in changed) {
                val now = assertNotNull(result.faceCalled(old.name))
                assertEquals(made.single().origins + old.origins + old.name, now.origins)
                assertSame(old.surface, now.surface)
                assertEquals(old.loops, now.loops)
            }
            read
        }
        assertEquals(counts.first(), counts.last())
    }
}
