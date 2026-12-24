package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** An upright fillet that ends on two roof slopes at once, taken off alone: the sharp edge ends on the slope it comes to. */
class FilletOffAtARidgeTest {
    /** A roof over everything, its ridge through [at] along [along]. */
    private fun roof(at: Vec3, along: Vec3): Body {
        val across = Vec3.Z cross along
        val section = listOf(Vec2(-FAR, -FAR), Vec2(FAR, -FAR), Vec2(FAR, -SLOPE * FAR), Vec2(0.0, 0.0), Vec2(-FAR, -SLOPE * FAR))
        val start = at + Vec3.Z * HIGH - along * FAR
        return Solids.extrude(Profile.polygon(section), Frame(start, across, Vec3.Z), 2 * FAR, "roof").orThrow()
    }

    private fun roofed(body: Body, at: Vec3, along: Vec3): Body = Booleans.intersect(body, roof(at, along)).orThrow()

    private fun Body.atCorner(edge: Edge): Boolean = abs(edge.midpoint.x) < NEAR && abs(edge.midpoint.y) < NEAR

    private fun offset(body: Body, face: Face): Body {
        val made = FaceOffsets.offset(body, face.name, -RADIUS).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made))
        val was = body.faces.associate { it.name to it.surface }
        made.faces.forEach { now -> was[now.name]?.let { assertEquals(it, now.surface, "the surface of ${now.name}") } }
        return made
    }

    private fun Body.upright(): Face = faces.single { face ->
        (face.surface as? Cylinder)?.radius == RADIUS
    }

    /** What the sharp corner holds more than the fillet, under a roof whose height falls by [fall] over that section in all. */
    private fun corner(fall: Double): Double = (1 - PI / 4) * RADIUS * RADIUS * HIGH - SLOPE * fall

    /** The distance to a ridge [off] the side it runs along, summed over the corner outside the fillet's quarter. */
    private fun besideARidge(off: Double): Double {
        val to = RADIUS - off
        fun part(t: Double): Double {
            val root = sqrt(RADIUS * RADIUS - t * t)
            return to * (RADIUS * t - (t * root + RADIUS * RADIUS * asin(t / RADIUS)) / 2) - RADIUS * t * t / 2 - root * root * root / 3
        }
        return 2 * part(to) - part(0.0) - part(RADIUS)
    }

    private fun post(): Body {
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(SIDE, 0.0), Vec2(SIDE, SIDE), Vec2(0.0, SIDE)))
        val sharp = Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2 * HIGH, "post").orThrow()
        return Blends.fillet(sharp, sharp.edges.filter { sharp.atCorner(it) }, RADIUS, "f").orThrow()
    }

    @Test
    fun theEdgeEndsOnTheSlopeItComesTo() = listOf(RADIUS / 4, RADIUS / 2).forEach { off ->
        val body = roofed(post(), Vec3(0.0, off, 0.0), Vec3.X)
        val made = offset(body, body.upright())
        assertEquals(body.faces.size - 1, made.faces.size)
        assertEquals(corner(besideARidge(off)), made.properties.volume - body.properties.volume, EXACT)
    }

    @Test
    fun theEdgeEndsOnTheRidgeThatRunsIntoIt() {
        val body = roofed(post(), Vec3.ZERO, Vec3(1.0, 1.0, 0.0).normalized())
        val made = offset(body, body.upright())
        assertEquals(body.faces.size - 1, made.faces.size)
        // The distance to the diagonal over the square, less that over the quarter disc.
        val fall = RADIUS * RADIUS * RADIUS / 3 * (3 - 2 * sqrt(2.0)) / sqrt(2.0)
        assertEquals(corner(fall), made.properties.volume - body.properties.volume, EXACT)
    }

    /** Under a post with a round foot, the fillet goes on round the foot inside both sides: it stays, a wall over its end. */
    @Test
    fun aFilletRoundTheFootThatTheEdgeNeverReachesStaysBehindAWall() {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.ArcTo(Vec2(SIDE, 0.0), Vec2(SIDE / 2, 0.0), true),
                Segment.LineTo(Vec2(SIDE, 2 * HIGH)),
                Segment.LineTo(Vec2(0.0, 2 * HIGH)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val sharp = Solids.extrude(Profile(outline), Frame(Vec3(0.0, SIDE, 0.0), Vec3.X, Vec3.Z), SIDE, "post").orThrow()
        val rim = sharp.edges.filter { abs(it.midpoint.y) < NEAR && it.midpoint.z < 2 * HIGH - NEAR }
        val off = RADIUS / 2
        val body = roofed(Blends.fillet(sharp, rim, RADIUS, "f").orThrow(), Vec3(0.0, off, 0.0), Vec3.X)
        val picked = body.faces.single { face ->
            face.surface is Cylinder && face.edges.any { abs(it.midpoint.x) < NEAR && abs(it.midpoint.y - RADIUS) < NEAR }
        }
        val made = offset(body, picked)
        val was = body.faces.map { it.name }.toSet()
        assertEquals(was.size, made.faces.size)
        assertEquals(setOf(picked.name), was - made.faces.map { it.name }.toSet())
        assertEquals(corner(besideARidge(off)), made.properties.volume - body.properties.volume, EXACT)
    }

    private companion object {
        const val SIDE = 10.0
        const val HIGH = 12.0
        const val FAR = 40.0
        const val SLOPE = 0.5
        const val RADIUS = 2.0
        const val NEAR = 1e-9
        const val EXACT = 1e-6
    }
}
