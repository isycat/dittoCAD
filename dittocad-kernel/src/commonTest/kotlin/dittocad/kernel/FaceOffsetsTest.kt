package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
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

    private companion object {
        const val LONG = 30.0
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val CORNER = 5.0
        const val HOLE = 1.5
        const val RADIUS = 1.0
        const val SLANT = 8.0
        const val GROWN = 0.5
    }
}
