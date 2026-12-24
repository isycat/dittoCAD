package dittocad.kernel

import dittocad.kernel.construct.CoveredWedge
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class CoveredWedgeTest {
    private val fit = Tolerance.DEFAULT

    private fun wedge(tip: Double, inset: Double): Body {
        val x = sqrt(10.0 * 10.0 - 0.4 * 0.4)
        val start = Vec2(x, -0.4)
        val sides = listOf(
            Segment.ArcTo(Vec2(x, 0.4), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(tip, 0.0)),
            Segment.LineTo(start),
        )
        val frame = Frame.WORLD.copy(origin = Vec3.Z * inset)
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), frame, 5.0 - 2 * inset, "wedge").orThrow()
    }

    @Test
    fun onlyASeparatePocketWhollyWithinTheWallsIsFilled() {
        val stock = wedge(8.0, 0.0)
        val tip = stock.faces.single { it.surface is Cylinder }
        assertNull(CoveredWedge.of(tip, 0.39, fit))
        val cover = assertNotNull(CoveredWedge.of(tip, 0.5, fit))
        val shallow = wedge(9.75, 0.5)
        val deep = wedge(9.5, 0.5)
        val primary = box(1.0, 1.0, 1.0)
        assertNull(cover.filled(Body(deep.faces + primary.faces)))
        assertNull(cover.filled(shallow))
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val core = Body(primary.faces + shallow.faces + boxes)
            var seen = 0
            val result = assertNotNull(
                cover.filled(core) { face ->
                    seen++
                    core.facesBeside(face)
                },
            )
            assertEquals(primary.faces.size + boxes.size, result.faces.size)
            assertSame(primary.faces.first(), result.faceNamed(primary.faces.first().name))
            seen
        }
        assertEquals(listOf(5, 5), counts)
    }
}
