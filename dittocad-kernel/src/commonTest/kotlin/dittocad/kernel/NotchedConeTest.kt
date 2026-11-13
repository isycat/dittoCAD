package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FOOT = 23.5
private const val TALL = 10.0
private const val BACK = 6.5
private const val HALF = 6.0
private const val FLOOR = 4.0

/**
 * A cone's flat top with a notch cut into the cone's side beside it (report 380: pulled up, the top of such a part
 * stopped at a radius of 8.846 for no reason its user could see). The cone narrows as its top rises. Where the top's
 * rim comes in to the notch's inner corners, the top's edges with the notch's two side walls close up, and the cone
 * meets the notch's back wall instead; where it comes in to the back wall, the top leaves the notch altogether and its
 * rim closes to a whole circle. The pull goes on through both, to the cone's point.
 */
class NotchedConeTest {
    /** A cone's frustum [FOOT] wide at its foot and [tall] high, narrower by as much as it is high. */
    private fun frustum(tall: Double): Body {
        val path = listOf(Vec2(FOOT, 0.0), Vec2(FOOT - tall, tall), Vec2(0.0, tall), Vec2(0.0, 0.0)).map(Segment::LineTo)
        return Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "f",
        ).orThrow()
    }

    /** The frustum with a notch 12 wide cut in from its side to [BACK] from its axis, from [FLOOR] up through its top. */
    private fun notched(tall: Double): Body =
        Booleans.subtract(frustum(tall), box(FOOT, 2 * HALF, 4 * TALL, Vec3(BACK, -HALF, FLOOR), "notch")).orThrow()

    private fun top(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.normalAt(face.edges.first().midpoint).z > 0.5 && face.edges.first().midpoint.z > FLOOR + 1.0
    }

    // How far the top rises to where its rim comes in to the notch's inner corners, to its back wall, and to the cone's point.
    private val corners = FOOT - TALL - sqrt(BACK * BACK + HALF * HALF)
    private val wall = FOOT - TALL - BACK
    private val point = FOOT - TALL

    @Test
    fun theTopIsPulledOnPastTheNotchsWallsAndPushedIn() {
        val body = notched(TALL)
        listOf(corners - 0.05, corners + 0.05, (corners + wall) / 2, wall + 0.1, wall + 1.0, point - 1.5, -3.0).forEach { by ->
            val pulled = Shells.moveFace(body, top(body).name, by).orThrow()
            assertNear(
                checkedProperties(notched(TALL + by)).volume,
                checkedProperties(pulled).volume,
                what = "pulled by $by, the taller cone with the same notch cut:",
            )
            assertEquals(body.faces.map { it.name }, pulled.faces.map { it.name }, "every face keeps its name")
        }
    }

    @Test
    fun theTopOnceClearOfTheNotchIsAWholeCircle() {
        val body = notched(TALL)
        val clear = Shells.moveFace(body, top(body).name, wall + 1.0).orThrow()
        assertEquals(listOf(1), top(clear).loops.map { it.coedges.size }, "the top's rim is one edge")
        assertTrue(top(clear).edges.single().isClosed, "that closes on itself")
    }

    @Test
    fun theTopGoesOutToTheConesPointAndInToTheNotchsFloor() {
        val body = notched(TALL)
        val range = Shells.moveRange(body, top(body).name)
        assertTrue(range.endInclusive in point - 1e-3..point, "out to the cone's point: ${range.endInclusive}")
        assertTrue(range.start in -(TALL - FLOOR)..-(TALL - FLOOR) + 1e-3, "in to the notch's floor: ${range.start}")
    }
}
