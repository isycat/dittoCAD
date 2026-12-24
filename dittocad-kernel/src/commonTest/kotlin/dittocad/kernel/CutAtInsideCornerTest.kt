package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Blends cut away along both walls of an L, whose top edges meet at an inside corner. Each blend's cutter ended where
 * its edge does, so the square past both ends was left standing as a post with two faces of its own. The blends' own
 * faces, built without a cutter, meet there in a mitre; cut away, they must take exactly as much and leave as many faces.
 */
class CutAtInsideCornerTest {
    @Test
    fun twoFilletsCutAlongAnLMeetInAMitre() = cutTakesWhatTheFilletDoes(block(l()))

    @Test
    fun aFilletCutInOneWithASmoothChainMeetsTheNextInAMitre() = cutTakesWhatTheFilletDoes(block(turningAway()))

    @Test
    fun twoChamfersCutAlongAnLMeetInAMitre() {
        val body = block(l())
        val built = Blends.chamfer(body, rim(body), SIZE, "f").orThrow()
        assertSameCut(built, cut(body, Section.Flat(SIZE)))
    }

    @Test
    fun twoFilletsCutWhereBothWallsSlopeOutwardMeetInAMitre() = cutTakesWhatTheFilletDoes(sloped(2.0))

    @Test
    fun twoFilletsCutWhereBothWallsSlopeInwardMeetInAMitre() = cutTakesWhatTheFilletDoes(sloped(-2.0))

    /** The side of one fillet's cutter that lies clear of its edge ran just past the other end of a short edge there. */
    @Test
    fun aFilletWiderThanTheShortEdgeItMeetsLeavesNoSliver() {
        val fit = Tolerance(FIT)
        val grazed = mouth(GRAZED + FIT / 2)
        val cut = assertNotNull(SectionCut.of(grazed, lip(grazed), Section.Round(1.0), "f", fit)).result()
        assertEquals(emptyList(), BodyCheck.findings(cut).map { it.message })
        val clear = mouth(GRAZED - 2 * FIT)
        val beside = assertNotNull(SectionCut.of(clear, lip(clear), Section.Round(1.0), "f", fit)).result()
        assertEquals(beside.faces.size, cut.faces.size)
        val taken = grazed.properties.volume - cut.properties.volume
        assertEquals(clear.properties.volume - beside.properties.volume, taken, FIT)
    }

    /** A block with a pocket whose mouth ends on short edges, [deep] long, where the block's side turns away below. */
    private fun mouth(deep: Double): Body {
        val side = listOf(Vec2(-10.0, -10.0), Vec2(6.0, -10.0), Vec2(0.0, -deep), Vec2(0.0, 5.0), Vec2(-10.0, 5.0))
        val hollow = listOf(Vec2(-4.0, -4.0), Vec2(-4.0, -9.0), Vec2(9.0, -9.0), Vec2(9.0, 9.0))
        val block = Solids.extrude(Profile.polygon(side), across(30.0), 30.0, "b").orThrow()
        return Booleans.subtract(block, Solids.extrude(Profile.polygon(hollow), across(20.0), 10.0, "p").orThrow()).orThrow()
    }

    private fun across(y: Double): Frame = Frame(Vec3.Y * y, Vec3.X, Vec3.Z)

    /** The pocket's edges on the block's upright side: the one along its mouth and the short one at each end of it. */
    private fun lip(body: Body): List<Edge> = body.edges.filter { edge ->
        val middle = edge.midpoint
        abs(middle.x) < NEAR && middle.z < NEAR && middle.z > -1.0 && middle.y > 10.0 - NEAR && middle.y < 20.0 + NEAR
    }

    private fun cutTakesWhatTheFilletDoes(body: Body) =
        assertSameCut(Blends.fillet(body, rim(body), SIZE, "f").orThrow(), cut(body, Section.Round(SIZE)))

    private fun cut(body: Body, section: Section): Body =
        assertNotNull(SectionCut.of(body, rim(body), section, "f", Tolerance.DEFAULT)).result()

    private fun assertSameCut(built: Body, cut: Body) {
        assertEquals(emptyList(), BodyCheck.findings(cut).map { it.message })
        assertEquals(built.faces.size, cut.faces.size)
        assertNear(built.properties.volume, cut.properties.volume)
    }

    /** The top edges along both walls of the L, on from the inside corner to where the block ends. */
    private fun rim(body: Body): List<Edge> = body.edges.filter { edge ->
        val middle = edge.midpoint
        val onTop = listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - HIGH) < NEAR }
        onTop && listOf(middle.x, middle.y).all { it > NEAR && it < LONG - NEAR }
    }

    /** An L of two bars across each other, the side of each that faces the inside corner [out] farther at its foot. */
    private fun sloped(out: Double): Body {
        val across = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(WALL + out, 0.0), Vec2(WALL, HIGH), Vec2(0.0, HIGH)))
        val lying = Solids.extrude(across, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), LONG, "l").orThrow()
        val upright = Solids.extrude(across, Frame(Vec3.Y * LONG, Vec3.X, Vec3.Z), LONG, "u").orThrow()
        return Booleans.union(lying, upright).orThrow()
    }

    private fun block(profile: Profile): Body = Solids.extrude(profile, Frame.WORLD, HIGH, "l").orThrow()

    /** An L with its inside corner at ([WALL], [WALL]), both walls square to each other. */
    private fun l(): Profile = Profile.polygon(
        listOf(
            Vec2(0.0, 0.0),
            Vec2(LONG, 0.0),
            Vec2(LONG, WALL),
            Vec2(WALL, WALL),
            Vec2(WALL, LONG),
            Vec2(0.0, LONG),
        ),
    )

    /** An L whose lying wall turns away through two arcs, one bent each way, before the block ends. */
    private fun turningAway(): Profile = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(LONG, 0.0)),
                Segment.LineTo(Vec2(LONG, WALL - 2 * BEND)),
                Segment.ArcTo(Vec2(LONG - BEND, WALL - BEND), Vec2(LONG - BEND, WALL - 2 * BEND), true),
                Segment.ArcTo(Vec2(LONG - 2 * BEND, WALL), Vec2(LONG - BEND, WALL), false),
                Segment.LineTo(Vec2(WALL, WALL)),
                Segment.LineTo(Vec2(WALL, LONG)),
                Segment.LineTo(Vec2(0.0, LONG)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        ),
    )

    private companion object {
        const val WALL = 5.0
        const val LONG = 20.0
        const val HIGH = 4.0
        const val SIZE = 0.8
        const val BEND = 2.0
        const val NEAR = 1e-6
        const val FIT = 1e-5

        /** How long a short edge is that the far side of a cutter for a radius of one passes the end of, at 45 degrees. */
        const val GRAZED = 0.2346331352698
    }
}
