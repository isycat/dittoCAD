package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block whose upright corner is rounded and whose top is a barrel's side, so the top edge of its flat wall is curved
 * and runs on smoothly into the round's own top edge. Rounded alone, that edge's fillet runs on past its end along the
 * wall's plane until the round of the corner, turning in under it, has cut it off: its contact on the wall ends on the
 * line the wall and the round touch along, where the two only touch, and its contact on the top where it crosses the
 * round past the edge's end, not where the round's whole cylinder crosses it as far back (the reference door-stop STEP fixture, the
 * fillet between its wall face 10 and floor face 55 beside round 9).
 */
class BlendEndsOnSmoothRunTest {
    /** Under a barrel so wide that its top is all but flat, the fillet also takes what one under a flat top does, made another way. */
    @Test
    fun aFilletOnACurvedEdgeRunsOnUntilTheRoundItRunsIntoCutsItOff() {
        val flat = block()
        val top = flat.edges.single { it.curve is Line && abs(it.midpoint.z - HIGH) < 1e-9 && abs(it.midpoint.x - WIDE) < 1e-9 }
        val taken = flat.properties.volume - Blends.fillet(flat, listOf(top), RADIUS, "f").orThrow().properties.volume
        val block = barrelled(ALL_BUT_FLAT)
        val before = TracingWork.capPoints
        val made = Blends.fillet(block, listOf(wallTop(block)), RADIUS, "f").orThrow()
        val solved = TracingWork.capPoints - before
        assertTrue(solved <= CAP_POINTS, "points solved on the caps of the curve through where the fillet touches the round: $solved")
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the check")
        assertEquals(block.faces.size + 1, made.faces.size, "its faces")
        val fillet = made.faces.single { it.name.value.startsWith("f[") }
        val furthest = fillet.edges.flatMap { listOf(it.startVertex, it.endVertex) }.maxOf { it.position.y }
        assertNear(PAST_END, furthest, 1e-2, "how far the fillet runs on past its edge's end:")
        assertNear(taken, block.properties.volume - made.properties.volume, 1e-2, "what the fillet takes:")
    }

    /**
     * The block standing on a plate that is flush with its back wall: the fillet round the foot of its wall and of its
     * corner's round, in the inside corner with the plate, stands out past the back wall's plane where the round comes
     * to touch it, and that plane cuts it off (the door stop's fillet round the foot of round 9, cut by its flat side
     * 37). Against the ring's volume in closed form, each of its circles taken as far round as the plane lets it.
     */
    @Test
    fun aFilletInAnInsideCornerIsCutOffByTheFlatFaceItsRoundComesToTouch() = insideCorner(Vec3.ZERO)

    /**
     * The same wherever the block stands. The fillet's contact on the plate crosses the back wall's plane as far back
     * along the edge as on past its end, each as far from the edge's end, and only the one back along the edge the plate
     * and the back wall share lies on the plate: it ends there, not at whichever of the two a rounding puts nearer (the
     * Reespirator's NEMA motor, its pocket floor's fillet ending where the pocket's corner round touches its side).
     */
    @Test
    fun aFilletInAnInsideCornerIsCutOffWhereverItStands() = PLACES.forEach { (x, y) -> insideCorner(Vec3(x, y, 0.0)) }

    private fun insideCorner(at: Vec3) {
        val corners = listOf(Vec2(WIDE + SPARE, 0.0), Vec2(WIDE + SPARE, DEEP), Vec2(0.0, DEEP), Vec2(0.0, 0.0))
        val outline = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), corners.map(Segment::LineTo)))
        val placed = Frame(at, Vec3.X, Vec3.Y)
        val plate = Solids.extrude(outline, placed, THICK, "b").orThrow()
        val post = Booleans.union(plate, block(placed = placed)).orThrow()
        val floor = post.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - THICK) < 1e-9 } }
        val foot = floor.edges.filter { edge ->
            post.faces.any { edge in it.edges && it !== floor && (it.surface is Cylinder || abs(it.normalAt(edge.midpoint).x) > 0.5) } &&
                edge.midpoint.x - at.x < WIDE + 1e-9
        }
        assertEquals(2, foot.size, "the wall's foot and the round's")
        val made = Blends.fillet(post, foot, RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the check at $at")
        val section = RADIUS * RADIUS * (1 - PI / 4)
        val flush = ring { rho -> asin(CORNER / rho) }
        assertNear(section * (DEEP - CORNER) + flush, made.properties.volume - post.properties.volume, 1e-6, "what the fillet adds at $at:")
        // Round the round's foot alone it runs on in front of the wall too, until the wall has cut it off: each circle of
        // the ring gains there what the back wall took from it, and the whole is a quarter of the ring.
        val alone = Blends.fillet(post, foot.filter { it.curve !is Line }, RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(alone).map { it.message }, "the check of the round's foot alone")
        assertNear(ring { PI / 2 }, alone.properties.volume - post.properties.volume, 1e-6, "what it adds alone:")
    }

    /** The volume of the fillet's ring round the corner's round, each of its circles taken through the angle [turned] gives its radius. */
    private fun ring(turned: (Double) -> Double): Double = (0 until STEPS).sumOf { step ->
        val rho = CORNER + RADIUS * (step + 0.5) / STEPS
        rho * turned(rho) * (RADIUS - sqrt(RADIUS * RADIUS - (CORNER + RADIUS - rho).pow(2))) * RADIUS / STEPS
    }

    /** The top edge of the flat wall at x = [WIDE]. */
    private fun wallTop(block: Body): Edge {
        val wall = block.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.x - WIDE) < 1e-9 } }
        return wall.edges.single { edge ->
            block.faces.any { it.surface is Cylinder && it.name.value.startsWith("barrel") && edge in it.edges }
        }
    }

    /** [block] under a barrel of [radius] lying askew over it, its top the barrel's side, [HIGH] up at its middle. */
    private fun barrelled(radius: Double): Body {
        val axis = Vec3(1.0, ASKEW, 0.0).normalized()
        val frame = Frame.fromZ(Vec3(WIDE / 2, DEEP / 2, HIGH - radius) - axis * LONG, axis)
        return Booleans.intersect(block(TALL), Solids.cylinder(radius, 2 * LONG, "barrel", frame).orThrow()).orThrow()
    }

    /** A block [high] tall whose far upright corner is rounded [CORNER]: its wall at x = [WIDE] runs smoothly into the round. */
    private fun block(high: Double = HIGH, placed: Frame = Frame.WORLD): Body {
        val centre = Vec2(WIDE - CORNER, DEEP - CORNER)
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WIDE, DEEP - CORNER)),
                Segment.ArcTo(Vec2(WIDE - CORNER, DEEP), centre, true),
                Segment.LineTo(Vec2(0.0, DEEP)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        return Solids.extrude(Profile(outline), placed, high, "p").orThrow()
    }

    private companion object {
        const val WIDE = 40.0
        const val DEEP = 30.0
        const val HIGH = 15.0
        const val TALL = 20.0
        const val CORNER = 6.0
        const val RADIUS = 2.0
        const val ALL_BUT_FLAT = 5000.0
        const val ASKEW = 0.3
        const val LONG = 100.0
        const val SPARE = 20.0
        const val THICK = 5.0
        const val STEPS = 20000

        // Where the block is stood for the second test: the motor's pocket corner, and spots whose roundings fall either way.
        val PLACES = listOf(
            -17.57 to -26.7,
            -23.57 to -19.07,
            0.1 to 0.2,
            -3.3 to 7.7,
            12.34 to -5.67,
            0.7 to 0.3,
            -0.3 to -0.7,
            101.1 to 33.3,
        )

        // Measured 3,578: the curve where the fillet's pipe meets the round passes through the point where they touch.
        const val CAP_POINTS = 6000L

        // Where the fillet's contact on the top, RADIUS in from the wall, crosses the corner's round: sqrt(6² − 4²) past its start.
        const val PAST_END = 28.47213595499958
    }
}
