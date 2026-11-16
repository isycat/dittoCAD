package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.scaled
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Bodies grown or shrunk about a point, the same every way: every length times the factor, every face kept by name. */
class ScaledBodyTest {
    private val about = Vec3(5.0, -2.0, 3.0)

    @Test
    fun aBoxWithAHoleGrowsTwiceAboutAPointAndKeepsItsFaces() {
        val plate = Booleans.subtract(box(40.0, 30.0, 10.0), cylinder(5.0, 10.0, Frame(Vec3(20.0, 15.0, 0.0), Vec3.X, Vec3.Y))).orThrow()
        val before = checkedProperties(plate)
        val grown = assertNotNull(plate.scaled(2.0, about))
        val after = checkedProperties(grown)
        assertNear(before.volume * 8, after.volume, 1e-9, "volume")
        assertNear(about + (before.centroid - about) * 2.0, after.centroid, 1e-6, "centroid")
        assertEquals(plate.faces.map { it.name }, grown.faces.map { it.name })
    }

    @Test
    fun aBallShrinksToAQuarterOfItsSize() {
        val ball = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -8.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 8.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -8.0))),
                ),
            ),
            Frame.WORLD,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "ball",
        ).orThrow()
        val shrunk = assertNotNull(ball.scaled(0.25, Vec3.ZERO))
        assertNear(4.0 / 3 * PI * 8.0, checkedProperties(shrunk).volume, 1e-6, "a ball of radius 2")
    }
}
