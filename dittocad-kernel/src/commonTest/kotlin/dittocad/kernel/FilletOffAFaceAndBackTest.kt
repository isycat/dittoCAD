package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Splits
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A post with rounded corners standing out of a wall, its flat underside just above where the wall runs on smoothly
 * into a round. The fillet round the post's foot rolls off the wall onto the round part-way along one rounded corner,
 * passes under the flat on the round, and rolls back onto the wall part-way along the other corner.
 */
class FilletOffAFaceAndBackTest {
    @Test
    fun aFilletRollsOffAWallOntoTheRoundBelowItAndBack() {
        val body = Booleans.union(wall(), post()).orThrow()
        val foot = body.edges.filter { edge -> stationsOn(edge).all { abs(it.y) < NEAR && abs(it.x) < WIDE + NEAR && it.z > NEAR } }
        assertEquals(EDGES, foot.size)
        val made = Blends.fillet(body, foot, RADIUS, "f").orThrow()
        checkedProperties(made)
        val over = RADIUS * RADIUS * (1 - PI / 4)
        assertEquals(EDGES + 2, made.faces.size - body.faces.size, "a fillet face for each edge, and two for each the ball crosses over on")
        assertNear(2 * (under() + over), slab(made) - slab(body), 1e-7, "what the fillet adds between the planes:")
    }

    private fun stationsOn(edge: Edge) = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)

    /** The volume of [body] between the planes a unit either side of the post's middle. */
    private fun slab(body: Body): Double {
        val past = Splits.byPlane(body, Vec3(-1.0, 0.0, 0.0), Vec3.X, "a").orThrow().front.single()
        return Splits.byPlane(past, Vec3(1.0, 0.0, 0.0), Vec3.X, "b").orThrow().rear.single().properties.volume
    }

    /**
     * What the fillet fills under the flat, on a plane across it: the outline from the round's centre over the ball's
     * centre, straight up to the flat and back along it and down the wall, less the round's and the ball's sectors.
     */
    private fun under(): Double {
        val apart = ROUND + RADIUS
        val down = RADIUS - GAP
        val out = sqrt(apart * apart - down * down)
        val turn = asin(down / apart)
        val beside = out - ROUND
        return out * down / 2 + beside * GAP - ROUND * ROUND * turn / 2 - RADIUS * RADIUS * (PI / 2 - turn) / 2
    }

    private fun wall(): Body {
        val start = Vec2(-10.0, 10.0)
        val outline = listOf(
            Segment.LineTo(Vec2(-10.0, -ROUND)),
            Segment.LineTo(Vec2(-ROUND, -ROUND)),
            Segment.ArcTo(Vec2(0.0, 0.0), Vec2(-ROUND, 0.0), true),
            Segment.LineTo(Vec2(0.0, 10.0)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, outline)), Frame(Vec3(-10.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 20.0, "w").orThrow()
    }

    private fun post(): Body {
        val block = Solids.box(Vec3(2 * WIDE, 5.0, HIGH), "p", Frame(Vec3(-WIDE, -1.0, GAP), Vec3.X, Vec3.Y)).orThrow()
        val along = block.edges.filter { abs(it.startVertex.position.y - it.endVertex.position.y) > 1.0 }
        return Blends.fillet(block, along, CORNER, "c").orThrow()
    }

    private companion object {
        const val ROUND = 1.0
        const val RADIUS = 0.5

        /** How far the post's flat underside stands above where the wall runs into the round. */
        const val GAP = 0.05

        /** Half the post's width, its height and its corners' radius. */
        const val WIDE = 3.0
        const val HIGH = 6.0
        const val CORNER = 1.0

        /** The post's foot: four flats and four corners. */
        const val EDGES = 8
        const val NEAR = 1e-6
    }
}
