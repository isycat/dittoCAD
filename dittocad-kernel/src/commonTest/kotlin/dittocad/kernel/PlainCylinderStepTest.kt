package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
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
import kotlin.test.assertTrue

/**
 * A pin with round ends: its side runs smoothly into a half ball at each end, and is no fillet. Pulled out, its
 * offset leaves both balls, so the side grows in place and steps down to each ball across a flat ring.
 */
class PlainCylinderStepTest {
    /** A side [RADIUS] round and [LONG] long between two half balls of its own radius. */
    private fun pin(): Body {
        val half = LONG / 2
        val path = listOf(
            Segment.ArcTo(Vec2(RADIUS, -half), Vec2(0.0, -half), true),
            Segment.LineTo(Vec2(RADIUS, half)),
            Segment.ArcTo(Vec2(0.0, half + RADIUS), Vec2(0.0, half), true),
            Segment.LineTo(Vec2(0.0, -half - RADIUS)),
        )
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, -half - RADIUS), path))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "pin")
            .orThrow()
    }

    @Test
    fun aPulledSideGrowsInPlaceAndStepsDownToBothEnds() {
        val body = pin()
        val side = body.faces.single { it.surface is Cylinder }
        val result = Shells.moveFace(body, side.name, STEP).orThrow()
        assertTrue(BodyCheck.findings(result).isEmpty())
        val grown = RADIUS + STEP
        assertEquals(grown, (assertNotNull(result.faceCalled(side.name)).surface as Cylinder).radius, Tolerance.DEFAULT.linear)
        assertEquals(body.faces.size + 2, result.faces.size)
        val ring = PI * (grown * grown - RADIUS * RADIUS)
        assertEquals(ring * LONG, result.properties.volume - body.properties.volume, Tolerance.DEFAULT.linear)
    }

    private companion object {
        const val RADIUS = 5.0
        const val STEP = 0.5
        const val LONG = 12.0
    }
}
