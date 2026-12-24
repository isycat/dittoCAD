package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A fillet's face offset by itself: rolled round the middle it had, or, with no radius left, gone alone from its chain. */
class FaceOffsetsTest {
    private fun extruded(section: List<Vec2>) =
        Solids.extrude(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "block").orThrow()

    /** A block, one upright corner rounded by [CORNER], its whole top rim filleted. */
    private fun block(): Body {
        val sharp = extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, WIDE), Vec2(0.0, WIDE)))
        val upright = sharp.edges.single { it.midpoint.distanceTo(Vec3(LONG, WIDE, HIGH / 2)) < 1e-9 }
        return Blends.fillet(sharp, listOf(upright), CORNER, "corner").orThrow().rimmed()
    }

    private fun Body.rimmed(): Body = Blends.fillet(
        this,
        edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - HIGH) < 1e-9 }
        },
        RADIUS,
        "rim",
    ).orThrow()

    private fun Body.bend(): Face = faces.single { it.surface is Torus }

    private fun offset(body: Body, face: Face, by: Double): Body {
        val made = FaceOffsets.offset(body, face.name, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val was = body.faces.associateBy { it.name }
        made.faces.filter { it.name != face.name }.mapNotNull { now -> was[now.name]?.let { now to it } }.forEach { (now, before) ->
            assertEquals(before.surface, now.surface, "the surface of ${now.name}")
        }
        return made
    }

    /** Between two radii round one middle, a quarter ring turned a quarter of the way round the corner's axis. */
    @Test
    fun aFilletRoundACornerGrowsOnWallsRoundTheMiddleItHad() {
        val body = block()
        val made = offset(body, body.bend(), GROWN)
        assertEquals(RADIUS + GROWN, (made.bend().surface as Torus).minor, 1e-9)
        assertEquals(body.faces.size + 4, made.faces.size)
        val reach = RADIUS + GROWN
        val area = PI / 4 * (reach * reach - RADIUS * RADIUS)
        val moment = (reach * reach * reach - RADIUS * RADIUS * RADIUS) / 3
        assertEquals(PI / 2 * ((CORNER - RADIUS) * area + moment), made.properties.volume - body.properties.volume, 1e-6)
    }

    @Test
    fun aFilletRoundACornerWithNoRadiusLeftGoesAloneFromItsRim() = goesAlone(block()) { it.bend() }

    @Test
    fun aStraightFilletWithNoRadiusLeftGoesAloneFromItsRim() = goesAlone(block()) { it.along(0.0) }

    /** The edge the back wall and the top meet in passes the fillet round the corner, inside it all the way: that goes too. */
    @Test
    fun aFilletBesideThatTheEdgeNeverReachesGoesWithIt() = goesAlone(block(), { it.bend() }) { it.along(WIDE) }

    /** Three fillets meet in a ball; one goes, and the other two run on to meet each other, as if it had never been there. */
    @Test
    fun aFilletThatEndsOnABallTakesTheBallWithIt() = listOf(0.0, SLANT, -SLANT).forEach { slant ->
        val sharp = extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG + slant, WIDE), Vec2(0.0, WIDE)))
        val at = Vec3(LONG + slant, WIDE, HIGH)
        val corner = sharp.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(at) < 1e-9 } }
        val body = Blends.fillet(sharp, corner, RADIUS, "corner").orThrow()
        corner.forEach { edge ->
            val rolled = body.faces.filter {
                it.surface is Cylinder
            }.minBy { face -> face.edges.minOf { it.midpoint.distanceTo(edge.midpoint) } }
            val made = offset(body, rolled, -RADIUS)
            assertEquals(body.faces.size - 2, made.faces.size)
            val never = Blends.fillet(sharp, corner - edge, RADIUS, "corner").orThrow()
            assertEquals(never.properties.volume, made.properties.volume, 1e-6, "slanting by $slant, without ${edge.midpoint}")
        }
    }

    /**
     * The fillet under a slot's bevelled rim, one round end of it with no radius left: the edge there passes the straight
     * fillets on either side, which go with it, and ends on the round at the slot's far end, cut back alike at both.
     */
    @Test
    fun aRoundEndOfASlotTakesTheStraightFilletsBesideItToTheFarEnd() {
        val plate = extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, WIDE), Vec2(0.0, WIDE)))
        val ends = listOf(LONG / 2 - HALF, LONG / 2 + HALF)
        val outline = ProfileLoop.Path(
            Vec2(ends[0], WIDE / 2 - INNER),
            listOf(
                Segment.LineTo(Vec2(ends[1], WIDE / 2 - INNER)),
                Segment.ArcTo(Vec2(ends[1], WIDE / 2 + INNER), Vec2(ends[1], WIDE / 2), true),
                Segment.LineTo(Vec2(ends[0], WIDE / 2 + INNER)),
                Segment.ArcTo(Vec2(ends[0], WIDE / 2 - INNER), Vec2(ends[0], WIDE / 2), true),
            ),
        )
        val slot = Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), HIGH + 2, "slot").orThrow()
        val slotted = Booleans.subtract(plate, slot).orThrow()
        val inside = { at: Vec3 -> at.x in 1.0..LONG - 1 && at.y in 1.0..WIDE - 1 }
        val rim = slotted.edges.filter { inside(it.midpoint) && abs(it.midpoint.z - HIGH) < 1e-9 }
        val bevelled = Blends.chamfer(slotted, rim, 1.0, "bevel").orThrow()
        val under = bevelled.edges.filter { inside(it.midpoint) && abs(it.midpoint.z - (HIGH - 1)) < 1e-9 }
        val body = Blends.fillet(bevelled, under, RIM, "under").orThrow()
        val picked = body.faces.first { it.surface is Torus }
        val made = offset(body, picked, -GROWN)
        assertEquals(body.faces.size - 3, made.faces.size)
        val far = made.faces.single { it.surface is Torus }
        val middle = (far.surface as Torus).frame.origin.x
        val corners = far.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it.position }
        val tips = corners.filter { abs(it.x - middle) > 1e-6 }
        assertEquals(2, tips.size)
        // The far round is cut back at both tips, never run on past where it began.
        val inwards = middle - LONG / 2
        assertTrue(tips.all { (it.x - middle) * inwards > 0.0 }, "tips at $tips, the round's axis at $middle")
        assertEquals(tips[0].x, tips[1].x, 1e-6)
        // Two sides at 135 degrees: the corner they make less the fillet's sector, along the straights and round the end.
        val half = PI / 8
        val reach = RIM * tan(half)
        val kite = RIM * reach
        val sector = RIM * RIM * half
        val out = kite * (2 * RIM + reach * cos(2 * half)) / 6 - sector * (RIM - 2 * RIM / 3 * sin(half) / half * cos(half))
        val along = (kite - sector) * 2 * 2 * HALF + PI * (INNER * (kite - sector) + out)
        // Beyond them, between the far round and the sides carried on, up to the tips.
        val run = abs(tips[0].x - middle)
        val steps = 400
        val low = -reach
        val high = reach * cos(2 * half)
        val carried = (0 until steps).sumOf { i ->
            val x = (i + 0.5) / steps * run
            (0 until steps).sumOf { j ->
                val z = low + (j + 0.5) / steps * (high - low)
                val ring = INNER + RIM - sqrt(RIM * RIM - (z + reach) * (z + reach))
                maxOf(0.0, sqrt(ring * ring - x * x) - INNER - maxOf(0.0, z))
            }
        } * run * (high - low) / steps / steps
        assertEquals(along + 2 * carried, made.properties.volume - body.properties.volume, 1e-6)
    }

    /** The straight fillet along the top of the wall at [y]. */
    private fun Body.along(y: Double): Face = faces.single { face ->
        (face.surface as? Cylinder)?.radius == RADIUS && face.edges.all { abs(it.midpoint.y - y) <= RADIUS + 1e-9 }
    }

    private fun goesAlone(body: Body, beside: (Body) -> Face? = { null }, pick: (Body) -> Face) {
        val gone = setOfNotNull(pick(body).name, beside(body)?.name)
        val made = offset(body, pick(body), -RADIUS)
        assertEquals(body.faces.map { it.name }.toSet() - gone, made.faces.map { it.name }.toSet())
        val added = made.properties.volume - body.properties.volume
        assertTrue(added > 0.0 && added < (1.0 - PI / 4) * RADIUS * RADIUS * (LONG + CORNER * PI / 2), "added $added")
    }

    /** A step's inner fillet cut deeper, half of it under a block on top: the groove runs on through the foot and the block. */
    @Test
    fun aFilletCutDeeperOpensTheFacesItEndsOn() {
        val inner = Vec2(0.0, 0.0)
        val step = extruded(listOf(Vec2(-WIDE, -WIDE), Vec2(WIDE, -WIDE), Vec2(WIDE, 0.0), inner, Vec2(0.0, WIDE), Vec2(-WIDE, WIDE)))
        val edge = step.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH / 2)) < 1e-9 }
        val round = Blends.fillet(step, listOf(edge), INNER, "inner").orThrow()
        val over = Profile.polygon(listOf(Vec2(-LONG, -WIDE / 2), Vec2(-GROWN, -WIDE / 2), Vec2(-GROWN, WIDE / 2), Vec2(-LONG, WIDE / 2)))
        val body = Booleans.union(
            round,
            Solids.extrude(over, Frame(Vec3(0.0, 0.0, HIGH), Vec3.X, Vec3.Y), HIGH, "over").orThrow(),
        ).orThrow()
        val made = offset(body, body.faces.single { it.surface is Cylinder }, -RADIUS)
        val section = PI / 4 * ((INNER + RADIUS) * (INNER + RADIUS) - INNER * INNER)
        val reach = INNER + RADIUS
        val away = INNER + GROWN
        val through = (reach * reach * acos(away / reach) - away * sqrt(reach * reach - away * away)) / 2
        assertEquals((section + through) * HIGH, body.properties.volume - made.properties.volume, 1e-6)
        assertEquals(section, body.footArea() - made.footArea(), 1e-6)
    }

    private fun Body.footArea(): Double =
        faces.filter { face -> face.edges.all { abs(it.midpoint.z) < 1e-9 } }.sumOf { abs(it.measure.area) }

    /** The fillet round a hole's rim, grown past the hole's axis, would cross itself. */
    @Test
    fun aFaceThatWouldCrossItselfIsRefused() {
        val hole = Solids.extrude(Profile.circle(HOLE), Frame(Vec3(WIDE / 2, WIDE / 2, -1.0), Vec3.X, Vec3.Y), HIGH + 2, "hole").orThrow()
        val drilled = Booleans.subtract(
            extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, WIDE), Vec2(0.0, WIDE))),
            hole,
        ).orThrow()
        val rim = drilled.edges.single { it.isClosed && abs(it.midpoint.z - HIGH) < 1e-9 }
        val body = Blends.fillet(drilled, listOf(rim), RADIUS, "rim").orThrow()
        assertNull(FaceOffsets.offset(body, body.bend().name, HOLE + GROWN).orNull())
    }

    /** A ball between three fillets, with no radius left: the three run on until they meet in a point, as three crossed cylinders do. */
    @Test
    fun aBallWithNoRadiusLeftLeavesItsFilletsToMeet() {
        val sharp = extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, WIDE), Vec2(0.0, WIDE)))
        val at = Vec3(LONG, WIDE, HIGH)
        val corner = sharp.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(at) < 1e-9 } }
        val body = Blends.fillet(sharp, corner, RADIUS, "corner").orThrow()
        val made = offset(body, body.faces.single { it.surface is Sphere }, -RADIUS)
        assertEquals(body.faces.size - 1, made.faces.size)
        assertEquals((2.0 - sqrt(2.0) - PI / 6) * RADIUS * RADIUS * RADIUS, made.properties.volume - body.properties.volume, 1e-6)
    }

    /**
     * The fillet between a wall and a rib, round the rib's rounded lower edge and grown past its own axis there. The
     * slanted wall under it, which it touched only at a corner, runs on over the gap and cuts the upright fillet off.
     */
    @Test
    fun aFilletGrownPastItsAxisGivesWayToTheFaceAtItsCorner() {
        val across = Frame(Vec3(-LONG, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val wall = listOf(Vec2(0.0, -HIGH), Vec2(WIDE, -HIGH), Vec2(WIDE, 2 * HIGH), Vec2(0.0, 2 * HIGH))
        val base = Solids.extrude(Profile.polygon(wall), across, 2 * LONG, "wall").orThrow()
        val outline = Profile.polygon(listOf(Vec2(-LONG, -WIDE), Vec2(0.0, -WIDE), Vec2(0.0, 1.0), Vec2(-LONG, 1.0)))
        val block = Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "rib").orThrow()
        val lower = block.edges.single { abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.z) < 1e-9 }
        val whole = Booleans.union(base, Blends.fillet(block, listOf(lower), RADIUS, "lower").orThrow()).orThrow()
        val foot = whole.edges.filter { abs(it.midpoint.y) < 1e-9 && it.midpoint.x < 1e-9 && it.midpoint.z in -1e-9..HIGH - 1e-9 }
        val under = listOf(Vec2(0.0, 0.0), Vec2(-LONG, 0.0), Vec2(-LONG, -LONG), Vec2(LEAN * LONG, -LONG))
        val cut = Solids.extrude(Profile.polygon(under), Frame(across.origin - Vec3.X, Vec3.Y, Vec3.Z), 2 * LONG + 2, "under").orThrow()
        val sharp = Booleans.subtract(whole, cut).orThrow()
        val body = Booleans.subtract(Blends.fillet(whole, foot, RADIUS, "foot").orThrow(), cut).orThrow()
        val made = offset(body, body.bend(), -HIGH / 2)
        assertEquals(body.faces.size - 1, made.faces.size)
        val moment = (5.0 / 6 - PI / 4) * RADIUS * RADIUS * RADIUS
        val left = (1.0 - PI / 4) * RADIUS * RADIUS * HIGH - moment / LEAN + moment * LEAN
        assertEquals(left, made.properties.volume - sharp.properties.volume, 1e-6)
    }

    /** The round of one of two holes that run into each other, grown: it ends on walls over the cusps, and nothing hangs past them. */
    @Test
    fun aRimThatEndsAtACuspGrowsOnAWallOverIt() {
        val reach = 1.0
        val plate = extruded(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, WIDE), Vec2(0.0, WIDE)))
        val middle = LONG / 2
        val drilled = listOf(middle - reach, middle + reach).fold(plate) { left, x ->
            val under = Frame(Vec3(x, WIDE / 2, -1.0), Vec3.X, Vec3.Y)
            Booleans.subtract(left, Solids.extrude(Profile.circle(HOLE), under, HIGH + 2, "hole$x").orThrow()).orThrow()
        }
        val rims = drilled.edges.filter { it.curve is Circle && abs(it.midpoint.z - HIGH) < 1e-9 }
        val body = Blends.fillet(drilled, rims, RIM, "rim").orThrow()
        val picked = body.faces.first { it.surface is Torus }
        val made = offset(body, picked, GROWN)
        assertEquals(body.faces.size + 4, made.faces.size)
        val ring = HOLE + RIM
        // Over each angle of the round the slab runs round the hole's axis from one cusp to the other.
        val steps = 2000
        val slab = (0 until steps).sumOf { step ->
            val angle = (step + 0.5) / steps * PI / 2
            val round = 2 * (PI - acos(reach / (ring - RIM * cos(angle))))
            val out = { radius: Double -> radius * radius * (ring / 2 - radius * cos(angle) / 3) }
            (out(RIM + GROWN) - out(RIM)) * round * PI / 2 / steps
        }
        assertEquals(slab, made.properties.volume - body.properties.volume, 1e-5)
    }

    private companion object {
        const val LEAN = 0.35
        const val LONG = 30.0
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val CORNER = 5.0
        const val HALF = 6.0
        const val HOLE = 1.5
        const val INNER = 2.0
        const val RIM = 0.3
        const val RADIUS = 1.0
        const val SLANT = 8.0
        const val GROWN = 0.5
    }
}
