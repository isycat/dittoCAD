package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CoveOpening
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CoveOpeningTest {
    private val radius = 10.0
    private val wall = 0.5
    private val start = Vec2(radius, wall)
    private val profile = Profile(
        ProfileLoop.Path(
            start,
            listOf(
                Segment.ArcTo(Vec2(10.4, 0.3), Vec2(radius, 0.0), false),
                Segment.LineTo(Vec2(11.0, -0.5)),
                Segment.LineTo(Vec2(13.0, -0.5)),
                Segment.LineTo(Vec2(13.0, 2.0)),
                Segment.LineTo(Vec2(8.0, 2.0)),
                Segment.LineTo(Vec2(8.0, wall)),
                Segment.LineTo(start),
            ),
        ),
    )
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val sweep = PI / 2.0
    private val part = Solids.revolve(profile, Frame.WORLD, axis, sweep, "ring").orThrow()
    private val pick = part.faces.single { it.surface is Torus }

    @Test
    fun thePassageMeetsBothInnerWallsAndStaysOneWallFromTheEnds() {
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val stock = Body(part.faces + others)
            var seen = 0
            val opening = CoveOpening(wall, Tolerance.DEFAULT) { stock.facesOn(it).also { seen++ } }
            val tool = assertNotNull(opening.section(pick)?.tool("shell"))
            assertEquals(4, seen)
            val arc = sweep - 2 * asin(wall / radius)
            // Two triangles of area 1/4 have their joint centroid 0.3 beyond the rim, before removing the sector.
            val section = 0.5 * (radius + 0.3)
            val sector = radius * wall * wall * acos(0.6) / 2 + wall * wall * wall * (1.0 - 0.6) / 3
            assertNear((section - sector) * arc, checkedProperties(tool).volume)
        }
    }

    @Test
    fun anOffsetThatStillHasItsRoundDoesNotUseTheSharpCorner() {
        assertNull(CoveOpening(wall / 2, Tolerance.DEFAULT, part::facesOn).section(pick))
    }
}
