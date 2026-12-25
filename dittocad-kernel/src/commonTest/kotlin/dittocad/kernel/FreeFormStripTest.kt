package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A free-form side of a block, square to the wall at its one end and running on smoothly into a flat side at its other,
 * offset by itself: the flat side stays, a wall stands where the two ran on, and the wall at the square end runs on to
 * it or is cut back.
 */
class FreeFormStripTest {
    @Test
    fun aFreeFormSideIsOffsetAloneFromTheOneItRunsInto() = listOf(OUT, -OUT).forEach { by ->
        val turn = Vec2(LONG - LEG, HIGH)
        val on = Vec2(-cos(TURN), -sin(TURN))
        val smooth = turn + on * LEG
        val far = Vec2(0.0, smooth.y + on.y * smooth.x / -on.x)
        val control = listOf(Vec2(LONG, HIGH), turn, smooth).map { Vec3(it.x, it.y, 0.0) }
        val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), control)
        val path = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(LONG, 0.0)),
                Segment.LineTo(Vec2(LONG, HIGH)),
                Segment.CurveTo(smooth, curve),
                Segment.LineTo(far),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val body = Solids.extrude(Profile(path), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), DEEP, "block").orThrow()
        val strip = body.faces.single { it.surface is BSplineSurface }
        val made = FaceOffsets.offset(body, strip.name, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one wall")
        val flat = body.faces.single { face ->
            face.surface is Plane && face !== strip &&
                face.edges.any { it in strip.edges && smoothEnd(it.midpoint, smooth) }
        }
        assertEquals(flat.surface, made.faces.single { it.name == flat.name }.surface, "the side it ran into")
        // Between a curve and its offset: its length by the distance, and what its turn opens.
        val length = abs(strip.measure.area) / DEEP
        assertEquals(DEEP * (length * by + TURN * by * by / 2), made.properties.volume - body.properties.volume, 1e-6)
    }

    private fun smoothEnd(p: Vec3, end: Vec2) = Vec2(p.x, p.y).distanceTo(end) < 1e-9

    private companion object {
        const val LONG = 10.0
        const val HIGH = 6.0
        const val DEEP = 4.0
        const val LEG = 3.0
        const val TURN = 0.4
        const val OUT = 0.25
    }
}
