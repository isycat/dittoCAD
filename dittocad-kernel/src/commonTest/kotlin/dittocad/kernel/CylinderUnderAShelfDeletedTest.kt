package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.cornerOpened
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

/**
 * A post whose flat wall rounds over into a hollow one, under a shelf whose underside is three flat faces: one over the
 * round, and one rising from it on either side, their creases ending at the round's two corners. With the round off the
 * flat wall runs on to the hollow one, across the face over the round and then the one beside it.
 */
class CylinderUnderAShelfDeletedTest {
    /** Where the round ends on the hollow wall, 60 degrees round from the flat one. */
    private val joint = Vec2(5.0, 5.0 * sqrt(3.0))

    private val hollow = Vec2(10.0, 10.0 * sqrt(3.0))

    private fun post(rounded: Boolean): Body {
        val corner = if (rounded) {
            listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.ArcTo(joint, Vec2(0.0, 0.0), true))
        } else {
            listOf(Segment.LineTo(Vec2(10.0, hollow.y - 10.0)))
        }
        val rest = listOf(
            Segment.ArcTo(Vec2(0.0, hollow.y), hollow, false),
            Segment.LineTo(Vec2(0.0, 30.0)),
            Segment.LineTo(Vec2(-30.0, 30.0)),
            Segment.LineTo(Vec2(-30.0, -30.0)),
            Segment.LineTo(Vec2(10.0, -30.0)),
        )
        val outline = Profile(ProfileLoop.Path(Vec2(10.0, -30.0), corner + rest))
        return Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 45.0, "post").orThrow()
    }

    /** What is cut off the shelf from the crease through [at] on: its underside rises 3 in 10 the way [out]. */
    private fun rising(at: Vec3, out: Vec3, name: String): Body {
        val section = listOf(Vec2(60.0, -10.0), Vec2(60.0, 18.0), Vec2(0.0, 0.0), Vec2(0.0, -10.0))
        val profile = Profile(ProfileLoop.Path(section.last(), section.map { Segment.LineTo(it) }))
        val crease = Frame(at, out, Vec3.Z)
        return Solids.extrude(profile, crease.copy(origin = at - crease.z * 80.0), 160.0, name).orThrow()
    }

    /** The post under the shelf, the crease behind the round falling [slope] as it runs from the round's corner over the flat wall. */
    private fun part(rounded: Boolean, slope: Double): Body {
        val along = Vec3(1.0, -slope, 0.0).normalized()
        val shelf = listOf(
            rising(Vec3(10.0, 0.0, 20.0), Vec3(0.0, -1.0, 0.0), "front"),
            rising(Vec3(joint.x, joint.y, 20.0), Vec3.Z cross along, "back"),
        ).fold(box(80.0, 80.0, 30.0, Vec3(-40.0, -40.0, 20.0), "shelf")) { left, cut -> Booleans.subtract(left, cut).orThrow() }
        return Booleans.union(post(rounded), shelf).orThrow()
    }

    private fun opened(body: Body): Body? {
        val round = body.faces.single { ((it.surface as? Cylinder)?.frame?.origin?.x ?: hollow.x) < 1.0 }
        return Rounds.cornerOpened(body, round.name, Tolerance.DEFAULT)
    }

    @Test
    fun theFlatWallRunsOnAcrossTheFacesAtTheRoundsCorner() {
        // The crease leaves the corner the way the hollow wall does, and the wall bends off it to one side.
        val made = assertNotNull(opened(part(rounded = true, slope = 1.0 / sqrt(3.0))))
        val sharp = part(rounded = false, slope = 1.0 / sqrt(3.0))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(MassProperties.of(sharp).volume, MassProperties.of(made).volume, 1e-6)
        assertEquals(sharp.faces.size, made.faces.size)
    }

    @Test
    fun aWallThatCrossesTheCreaseAndComesBackIsNotRunOnPastIt() {
        // A sliver of the face over the round is left between the crease and the wall, which this way of closing has no face for.
        assertNull(opened(part(rounded = true, slope = 0.45)))
    }
}
