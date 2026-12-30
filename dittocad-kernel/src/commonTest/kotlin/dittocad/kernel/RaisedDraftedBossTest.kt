package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SteppedPlane
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RaisedDraftedBossTest {
    private val fit = Tolerance.DEFAULT
    private val half = 5.0
    private val cut = 0.2
    private val height = 1.0
    private val angle = PI / 18.0

    // A square boss with one corner cut short, its four sides and the cut drafted in towards its top.
    private val outline = listOf(
        Vec2(-half, -half),
        Vec2(half, -half),
        Vec2(half, half - cut),
        Vec2(half - cut, half),
        Vec2(-half, half),
    )
    private val stock = Solids.extrude(
        Profile(ProfileLoop.Path(outline.first(), (outline.drop(1) + outline.first()).map { Segment.LineTo(it) })),
        Frame.WORLD,
        height,
        "boss",
    ).orThrow()
    private val walls = stock.faces.filter { face -> face.surface is Plane && abs((face.surface as Plane).frame.z.z) < fit.angular }
    private val boss = Shells.draft(stock, walls.mapTo(LinkedHashSet()) { it.name }, angle, Frame.WORLD, fit).orThrow()
    private val top = boss.faces.single { face -> face.edges.all { it.midpoint.z == height } }

    // The legs of the corner the cut takes off the square drawn in at a height: they shrink to none.
    private fun cutLeg(z: Double) = cut - tan(angle) * (2.0 - sqrt(2.0)) * z

    @Test
    fun aRaisedTopPastWhereTheCutClosesFollowsTheOtherWalls() {
        val legAtTop = cutLeg(height)
        assertTrue(legAtTop > 0.0)
        val lift = 2.0
        assertTrue(cutLeg(height + lift) < 0.0)
        val result = assertNotNull(SteppedPlane(boss, top, fit).carried(Vec3.Z * lift))
        assertEquals(emptyList(), BodyCheck.findings(result))
        val k = tan(angle)
        val side = { z: Double -> 2.0 * half - 2.0 * k * z }
        val square = (side(height).let { it * it * it } - side(height + lift).let { it * it * it }) / (6.0 * k)
        val corner = legAtTop * legAtTop * legAtTop / (6.0 * k * (2.0 - sqrt(2.0)))
        assertNear(square - corner, MassProperties.of(result).volume - MassProperties.of(boss).volume, 1e-7)
        val raised = assertNotNull(result.faceCalled(top.name))
        assertEquals(4, raised.edges.size)
        assertTrue(raised.edges.all { it.midpoint.z == height + lift })
    }
}
