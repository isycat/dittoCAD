package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two discs on a neck filleted into both, the neck's face deleted. The two fillets run on to the circle they cross
 * in, halfway along where the neck was: neither is left with its rim gone and no area.
 */
class NeckBetweenFilletsDeletedTest {
    @Test
    fun theFilletsRunOnToWhereTheyCross() {
        val path = listOf(
            Segment.LineTo(Vec2(WIDE, 0.0)),
            Segment.LineTo(Vec2(WIDE, THICK)),
            Segment.LineTo(Vec2(NECK + FILLET, THICK)),
            Segment.ArcTo(Vec2(NECK, THICK + FILLET), Vec2(NECK + FILLET, THICK + FILLET), false),
            Segment.LineTo(Vec2(NECK, THICK + FILLET + LONG)),
            Segment.ArcTo(Vec2(NECK + FILLET, THICK + 2 * FILLET + LONG), Vec2(NECK + FILLET, THICK + FILLET + LONG), false),
            Segment.LineTo(Vec2(WIDE, THICK + 2 * FILLET + LONG)),
            Segment.LineTo(Vec2(WIDE, 2 * THICK + 2 * FILLET + LONG)),
            Segment.LineTo(Vec2(0.0, 2 * THICK + 2 * FILLET + LONG)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val body = Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)),
            Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "spool",
        ).orThrow()
        val neck = body.faces.single { (it.surface as? Cylinder)?.radius == NECK }

        val made = Heals.deleteFaces(body, setOf(neck.name)).orThrow()

        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message })
        assertEquals(body.faces.size - 1, made.faces.size)
        // What each fillet's arc, run on half the neck's length, holds outside the neck.
        val half = LONG / 2
        val out = NECK + FILLET
        val roots = (half * sqrt(FILLET * FILLET - half * half) + FILLET * FILLET * asin(half / FILLET)) / 2
        val each = PI * ((out * out + FILLET * FILLET - NECK * NECK) * half - half * half * half / 3 - 2 * out * roots)
        assertNear(2 * each, made.properties.volume - body.properties.volume, 1e-9, "gained:")
    }

    private companion object {
        const val WIDE = 3.0
        const val THICK = 1.0
        const val NECK = 1.3
        const val FILLET = 0.4
        const val LONG = 0.2
    }
}
