package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ClosedBevel
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ClosedBevelTest {
    private val width = 30.0
    private val radius = 4.0
    private val cut = 0.5

    private fun plate(): Body {
        val block = box(width, 20.0, 10.0)
        val side = FaceName("box.side0")
        val corners = listOf("box.side1", "box.side3").flatMap { Blends.edgesBetween(block, side, FaceName(it)) }
        val rounded = Blends.fillet(block, corners, radius, "round").orThrow()
        val foot = Blends.edgesBetween(rounded, FaceName("box.bottom"), side)
        return Blends.chamfer(rounded, foot, cut, "bevel", chain = true).orThrow()
    }

    private fun betweenTurns(body: Body) = body.faces.single { face ->
        face.name.value.startsWith("bevel") && face.surface is Plane && body.facesBeside(face).count { it.surface is Cone } == 2
    }

    @Test
    fun aDragRestoresJustTheStraightEdgeBetweenTwoTurns() {
        val body = plate()
        val face = betweenTurns(body)
        val normal = face.normalAt(face.edges.first().midpoint)
        val expected = checkedProperties(body).volume + (width - 2 * radius) * cut * cut / 2
        val made = Shells.shiftFace(body, face.name, normal * cut).orThrow()
        assertNear(expected, checkedProperties(made).volume)
        assertEquals(body.faces.size + 1, made.faces.size)
        assertNull(made.faceCalled(face.name))
        body.facesBeside(face).filter { it.surface is Cone }.forEach { assertSame(it, made.faceCalled(it.name)) }
        assertNull(ClosedBevel(body, face, Tolerance.DEFAULT).pulled(cut / 2))
    }

    @Test
    fun onlyTheFourFacesSharingAnEdgeAreAsked() {
        val body = plate()
        val face = betweenTurns(body)
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + others)
            var seen = 0
            val change = ClosedBevel(model, face, Tolerance.DEFAULT) { edge ->
                seen++
                model.facesOn(edge)
            }
            val result = assertNotNull(change.pulled(cut))
            assertSame(others.last(), result.faceCalled(others.last().name))
            return seen
        }
        assertEquals(4, visits(10))
        assertEquals(4, visits(1000))
    }
}
