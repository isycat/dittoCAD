package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TangentLand
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class TangentLandTest {
    private fun blank(): Body {
        val start = Vec2(3.0, -1.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(2.0, 0.0), Vec2(3.0, 0.0), false),
            Segment.ArcTo(Vec2(0.0, 2.0), Vec2(0.0, 0.0), true),
            Segment.ArcTo(Vec2(-1.0, 3.0), Vec2(0.0, 3.0), false),
            Segment.LineTo(Vec2(-2.0, 3.0)),
            Segment.LineTo(Vec2(-2.0, -2.0)),
            Segment.LineTo(Vec2(3.0, -2.0)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, HEIGHT, "bar").orThrow()
    }

    @Test
    fun onlyTheQuarterCircleGrowsBetweenTheTangentCuts() {
        val body = blank()
        val face = body.faces.single { it.surface is Cylinder && it.forward }
        val made = Shells.moveFace(body, face.name, STEP).orThrow()
        val radius = (face.surface as Cylinder).radius
        val swept = STEP * (2 * radius + STEP) * PI / 4
        assertNear(HEIGHT * swept, checkedProperties(made).volume - checkedProperties(body).volume)
        assertNear(radius + STEP, (assertNotNull(made.faceCalled(face.name)).surface as Cylinder).radius)
        body.faces.filter { it.surface is Cylinder && !it.forward }.forEach { assertSame(it, made.faceCalled(it.name)) }
        val land = TangentLand(body, Tolerance.DEFAULT)
        assertNull(land.raised(face.name, -STEP))
        assertNull(land.raised(face.name, 1.0))
    }

    @Test
    fun unrelatedBoxesAddNoEdgeVisits() {
        val body = blank()
        val face = body.faces.single { it.surface is Cylinder && it.forward }
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val land = TangentLand(model, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val result = assertNotNull(land.raised(face.name, STEP))
            assertSame(far.last(), result.faceCalled(far.last().name))
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }

    private companion object {
        const val HEIGHT = 3.0
        const val STEP = 0.5
    }
}
