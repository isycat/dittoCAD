package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HALF = 10.0
private const val DEPTH = 2.0
private const val LAND = 0.6
private const val FLANK = 20.0 * PI / 180
private const val ARC = 0.6

/**
 * A groove like a gear's tooth space (Wabeco Pignon d'avance N°11's root, its first fillet made 1.4 times larger): two
 * flanks 20 degrees off upright and a flat root 1.2 wide, its edge on one side filleted by 1. A smaller fillet of the
 * edge on the other side, whose contact on the root would lie past where the first fillet leaves it, rests on that
 * fillet instead, inside it, and the root is left nothing of. A larger one, that the first is too small to rest inside,
 * is made as if it came first, the first inside it: both keep their sizes whichever was made first. Where the root
 * rounds into one flank on an arc drawn in the groove's own profile, no fillet, a few degrees off the flank as the gear's
 * file has it, a fillet too large to rest inside it passes over it as well, to rest on both flanks.
 */
class FilletOntoARoundAcrossARootTest {
    private fun foot(side: Double) = Vec2(side * LAND, -DEPTH)

    private fun upFlank(side: Double) = Vec2(side * sin(FLANK), cos(FLANK))

    /** Into the groove off the flank on the side [side]. */
    private fun inward(side: Double) = Vec2(-side * cos(FLANK), sin(FLANK))

    private fun Vec2.dot(other: Vec2): Double = x * other.x + y * other.y

    private fun alongX(loop: ProfileLoop.Path, name: String): Body =
        Solids.extrude(Profile(loop), Frame(Vec3(-HALF, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * HALF, name).orThrow()

    private fun grooved(): Body {
        val block = box(2 * HALF, 2 * HALF, HALF, Vec3(-HALF, -HALF, -HALF), "block")
        val reach = (DEPTH + 1.0) / cos(FLANK)
        val groove = ProfileLoop.Path(
            foot(-1.0),
            listOf(foot(1.0), foot(1.0) + upFlank(1.0) * reach, foot(-1.0) + upFlank(-1.0) * reach, foot(-1.0)).map(Segment::LineTo),
        )
        return Booleans.subtract(block, alongX(groove, "groove")).orThrow()
    }

    /** The foot of [point] on the flank on the side [side]. */
    private fun onFlank(point: Vec2, side: Double) = foot(side) + upFlank(side) * (point - foot(side)).dot(upFlank(side))

    /** What both fillets fill of the groove: one of [first] on the left, and one of [radius] inside it on the right. */
    private fun filled(first: Double, radius: Double): ProfileLoop.Path {
        // The first ball: a radius off the root and off the left flank.
        val big = Vec2(-LAND + first * (1.0 - sin(FLANK)) / cos(FLANK), -DEPTH + first)
        // The second: a radius off the right flank, along it t up, and its radius short of the first's off that one's centre.
        val q = foot(1.0) + inward(1.0) * radius - big
        val b = upFlank(1.0).dot(q)
        val t = -b - sqrt(b * b - (q.dot(q) - (first - radius) * (first - radius)))
        val second = foot(1.0) + inward(1.0) * radius + upFlank(1.0) * t
        val between = big + (second - big) * (first / (second - big).length)
        return ProfileLoop.Path(
            onFlank(big, -1.0),
            listOf(
                Segment.LineTo(foot(-1.0)),
                Segment.LineTo(foot(1.0)),
                Segment.LineTo(onFlank(second, 1.0)),
                Segment.ArcTo(between, second, false),
                Segment.ArcTo(onFlank(big, -1.0), big, false),
            ),
        )
    }

    private fun rootEdge(body: Body, side: Double) =
        body.edges.single { it.curve is Line && abs(it.midpoint.z + DEPTH) < 1e-9 && abs(it.midpoint.y - side * LAND) < 1e-9 }

    @Test
    fun theSmallerFilletRestsOnTheFirst() {
        val groove = grooved()
        val first = Blends.fillet(groove, listOf(rootEdge(groove, -1.0)), 1.0, "first").orThrow()
        listOf(0.75, 0.85).forEach { radius ->
            val second = Blends.fillet(first, listOf(rootEdge(first, 1.0)), radius, "second").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(second), "a sound solid at $radius")
            assertNear(
                groove.properties.volume + alongX(filled(1.0, radius), "fill").properties.volume,
                second.properties.volume,
                1e-9,
                "volume at $radius:",
            )
        }
    }

    @Test
    fun aLargerFilletHasTheFirstInsideIt() {
        val groove = grooved()
        val first = Blends.fillet(groove, listOf(rootEdge(groove, -1.0)), 0.6, "first").orThrow()
        listOf(1.2, 1.4).forEach { radius ->
            val second = Blends.fillet(first, listOf(rootEdge(first, 1.0)), radius, "second").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(second), "a sound solid at $radius")
            assertEquals(1, second.faces.count { it.name.value.startsWith("first[") }, "the first still there at $radius")
            assertNear(
                // The larger on the right and the first inside it fill what they would mirrored.
                groove.properties.volume + alongX(filled(radius, 0.6), "fill").properties.volume,
                second.properties.volume,
                1e-9,
                "volume at $radius:",
            )
        }
    }

    /**
     * The groove with its root rounding into the left flank on an arc of 0.6 drawn in its profile: tangent to the root,
     * its centre 0.05 nearer the flank than a fillet's, so it meets the flank a few degrees off it.
     */
    private fun arcRooted(): Body {
        val block = box(2 * HALF, 2 * HALF, HALF, Vec3(-HALF, -HALF, -HALF), "block")
        val reach = (DEPTH + 1.0) / cos(FLANK)
        val centre = Vec2(-LAND + ARC * (1.0 - sin(FLANK)) / cos(FLANK) - 0.05, -DEPTH + ARC)
        // Where the arc meets the left flank: foot + up t, a radius from the centre, the crossing nearer the root.
        val q = foot(-1.0) - centre
        val b = upFlank(-1.0).dot(q)
        val meets = foot(-1.0) + upFlank(-1.0) * (-b + sqrt(b * b - (q.dot(q) - ARC * ARC)))
        val groove = ProfileLoop.Path(
            Vec2(centre.x, -DEPTH),
            listOf(
                Segment.LineTo(foot(1.0)),
                Segment.LineTo(foot(1.0) + upFlank(1.0) * reach),
                Segment.LineTo(foot(-1.0) + upFlank(-1.0) * reach),
                Segment.LineTo(meets),
                Segment.ArcTo(Vec2(centre.x, -DEPTH), centre, true),
            ),
        )
        return Booleans.subtract(block, alongX(groove, "groove")).orThrow()
    }

    /** What a ball of [radius] resting on both flanks fills of the groove with sharp root corners. */
    private fun bridged(radius: Double): ProfileLoop.Path {
        val centre = Vec2(0.0, -DEPTH + (radius - LAND * cos(FLANK)) / sin(FLANK))
        return ProfileLoop.Path(
            onFlank(centre, -1.0),
            listOf(
                Segment.LineTo(foot(-1.0)),
                Segment.LineTo(foot(1.0)),
                Segment.LineTo(onFlank(centre, 1.0)),
                Segment.ArcTo(onFlank(centre, -1.0), centre, false),
            ),
        )
    }

    @Test
    fun aLargerFilletPassesOverAnArcOfTheProfileToTheFlankAcross() {
        val groove = arcRooted()
        val sharp = grooved()
        listOf(1.25, 1.35).forEach { radius ->
            val filleted = Blends.fillet(groove, listOf(rootEdge(groove, 1.0)), radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            assertNear(
                sharp.properties.volume + alongX(bridged(radius), "fill").properties.volume,
                filleted.properties.volume,
                1e-9,
                "volume at $radius:",
            )
        }
    }
}
