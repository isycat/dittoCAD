package dittocad.kernel

import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A chamfer bevels an edge of the solid. A face between two sides that would meet further from it than the solid is
 * across bevels no edge of it: the flat top of a rib whose walls are drafted a degree each is the rib's top, not a
 * chamfer a hundred millimetres in size, and a resize of it would move nothing the solid has.
 */
class FarMeetingSidesNoChamferTest {
    /** A rib [wide] across its top and 30 mm tall, its walls leaning in by [lean] each, run 10 mm along y. */
    private fun rib(wide: Double, lean: Double): Body {
        val foot = wide / 2 + 30.0 * tan(lean)
        val outline = Profile.polygon(listOf(Vec2(-foot, 0.0), Vec2(foot, 0.0), Vec2(wide / 2, 30.0), Vec2(-wide / 2, 30.0)))
        return Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 10.0, "rib").orThrow()
    }

    private fun top(body: Body) = body.faces.single { face ->
        (face.surface as? Plane)?.let { abs(abs(it.frame.z.z) - 1.0) < 1e-9 && abs(it.frame.origin.z - 30.0) < 1e-9 } == true
    }

    @Test
    fun theTopOfARibWithWallsDraftedADegreeIsNoChamfer() {
        val body = rib(4.0, PI / 180.0)
        assertNull(ChamferMoves.chamferOf(body, top(body).name), "the rib's top read as a chamfer")
    }

    /** A plate with a rib along it 40 mm across its top and 4 mm tall, its walls leaning in 1 in 2 and running into the plate through 1 mm rounds. */
    @Test
    fun theTopOfALowRibWiderThanItsWallsAndTheRoundsAtTheirFeetRunIsNoChamfer() {
        val wall = Vec2(-1.0, 2.0) * (1.0 / Vec2(1.0, 2.0).length)
        val out = Vec2(wall.y, -wall.x)
        // The round's centre: 1 mm above the plate and 1 mm out of the wall through the top's corner.
        val top = Vec2(20.0, 30.0)
        val up = (27.0 - top.y - out.y) / wall.y
        val centre = top + out + wall * up
        val right = listOf(Vec2(centre.x, 26.0), centre - out, top)
        val mirrored = { p: Vec2 -> Vec2(-p.x, p.y) }
        val outline = ProfileLoop.Path(
            Vec2(-30.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(30.0, 0.0)),
                Segment.LineTo(Vec2(30.0, 26.0)),
                Segment.LineTo(right[0]),
                Segment.ArcTo(right[1], centre, false),
                Segment.LineTo(top),
                Segment.LineTo(mirrored(top)),
                Segment.LineTo(mirrored(right[1])),
                Segment.ArcTo(mirrored(right[0]), mirrored(centre), false),
                Segment.LineTo(Vec2(-30.0, 26.0)),
                Segment.LineTo(Vec2(-30.0, 0.0)),
            ),
        )
        val body = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 60.0, "rib").orThrow()
        assertNull(ChamferMoves.chamferOf(body, top(body).name), "the wide top of a low rib read as a chamfer")
    }

    @Test
    fun theTopOfARibWithWallsMeetingAboveItIsAChamfer() {
        val body = rib(4.0, PI / 6.0)
        assertNotNull(ChamferMoves.chamferOf(body, top(body).name), "the top of walls meeting 3.5 mm above it")
    }
}
