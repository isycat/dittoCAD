package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An inside corner of a floor, a wall and a disc's face standing on the floor and leaning away from the wall, the wall's
 * foot rounded into the floor and the upright corner between wall and disc rounded down onto that foot round: two
 * smooth chains of faces, the floor running on into the foot round and the disc into the upright round. Smaller rounds
 * of one radius on the disc's foot, where the disc meets the foot round and where the upright meets the foot round roll
 * one ball between the two chains. Coming along the disc's foot towards the wall, it passes from one face of a chain to
 * the next where its contact crosses the line the two meet along. With the upright larger than the foot round it passes
 * onto the upright first and rolls on the floor and the upright, two faces that share no edge, before it passes onto the
 * foot round; with it smaller, it passes onto the foot round first and rolls along the edge between disc and foot round.
 */
class BallBetweenFaceChainsTest {
    @Test
    fun theBallRollsBetweenTheFloorAndTheUprightWhereItPassesOntoTheUprightFirst() {
        val (stood, made) = rounded(PASSING_ONTO_UPRIGHT_FIRST)
        val between = made.faces.single { it.name.value == "ball[${nameOf(stood, "floor")}|${nameOf(stood, "upright")}]" }
        val floor = made.faces.single { it.name.value == nameOf(stood, "floor") }
        val upright = made.faces.single { it.name.value == nameOf(stood, "upright") }
        between.vertices().forEach { vertex ->
            val onFloor = abs(floor.surface.signedDistance(vertex)) <= ON
            val onUpright = abs(upright.surface.signedDistance(vertex)) <= ON
            assertTrue(
                onFloor || onUpright,
                "the ball's face between the chains ends where it touches the floor or the upright, not at $vertex",
            )
        }
        assertEquals(2, between.vertices().count { abs(floor.surface.signedDistance(it)) <= ON }, "it touches the floor along one side")
        assertTrue(checkedProperties(made).volume > checkedProperties(stood).volume, "inside rounds fill the corner")
    }

    @Test
    fun theBallRollsAlongTheEdgeBetweenDiscAndFootRoundWhereItPassesOntoTheFootRoundFirst() {
        val (stood, made) = rounded(PASSING_ONTO_FOOT_FIRST)
        assertTrue(made.faces.any { it.name.value == "ball[${nameOf(stood, "disc")}|${nameOf(stood, "foot")}]" })
        assertTrue(checkedProperties(made).volume > checkedProperties(stood).volume, "inside rounds fill the corner")
    }

    @Test
    fun theBallRollsAlongTheEdgeBetweenFloorAndUprightWhereTheUprightReachesTheFloor() {
        val (stood, made) = rounded(REACHING_THE_FLOOR)
        assertTrue(made.faces.any { it.name.value == "ball[${nameOf(stood, "floor")}|${nameOf(stood, "upright")}]" })
        assertTrue(checkedProperties(made).volume > checkedProperties(stood).volume, "inside rounds fill the corner")
    }

    @Test
    fun theBallRollsBetweenAFloorThatBendsAwayAndTheUpright() {
        // The centre's path between a bent floor and the upright is no line or circle: where the two offsets meet, traced.
        val (stood, made) = rounded(PASSING_ONTO_UPRIGHT_FIRST, bent = true)
        assertTrue(made.faces.any { it.name.value == "ball[${nameOf(stood, "bent")}|${nameOf(stood, "upright")}]" })
        assertTrue(checkedProperties(made).volume > checkedProperties(stood).volume, "inside rounds fill the corner")
    }

    /** The corner with its foot round and its upright round of [upright], before and after the small rounds. */
    private fun rounded(upright: Double, bent: Boolean = false): Pair<Body, Body> {
        val sharp = sharp(bent)
        val foot = sharp.edges.single { it.midpoint.let { m -> abs(m.y) < E && abs(m.z) < E && m.x > 0 && m.x < SIZE } }
        val footed = Blends.fillet(sharp, listOf(foot), FOOT, "foot").orThrow()
        val corner = footed.edges.single { it.midpoint.let { m -> abs(m.x) < E && abs(m.y) < E && m.z > 0 && m.z < SIZE } }
        val stood = Blends.fillet(footed, listOf(corner), upright, "upright").orThrow()
        val kinds = { edge: Edge -> stood.facesOn(edge).map { it.name.value.substringBefore('[').substringBefore('.') }.toSet() }
        val small = stood.edges.filter { kinds(it) in BALL_ROLLS_BETWEEN && it.distanceTo(Vec3.ZERO) < SIZE / 2 }
        return stood to Blends.fillet(stood, small, BALL, "ball").orThrow()
    }

    /** The name of the corner's face of [kind]: the floor's top, the disc's face to the corner, or a round. */
    private fun nameOf(body: Body, kind: String): String {
        val start = mapOf("floor" to "floor.top", "bent" to "floor.side0", "disc" to "disc.side1").getOrElse(kind) { "$kind[" }
        return body.faces.single { it.name.value.startsWith(start) }.name.value
    }

    private fun Face.vertices(): List<Vec3> = loops.flatMap { loop -> loop.coedges.map { it.startVertex.position } }

    /** Floor z < 0, or where [bent] a cylinder of [BEND] lying along x with its top there, wall y < 0, and the disc on the far side of a face through the z axis leaning [TILT] off square to the wall. */
    private fun sharp(bent: Boolean = false): Body {
        val floor = if (bent) {
            Solids.cylinder(BEND, 4 * SIZE, "floor", Frame(Vec3(-2 * SIZE, 0.0, -BEND), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))).orThrow()
        } else {
            box(2 * SIZE, 2 * SIZE, SIZE, Vec3(-SIZE, -SIZE, -SIZE), "floor")
        }
        val wall = box(2 * SIZE, SIZE, 2 * SIZE, Vec3(-SIZE, -SIZE, -SIZE), "wall")
        val out = Vec3(cos(TILT), sin(TILT), 0.0)
        val along = Vec3(-sin(TILT), cos(TILT), 0.0)
        val disc = Solids.box(
            Vec3(SIZE, 2 * SIZE, 2 * SIZE),
            "disc",
            Frame(out * -SIZE + along * -SIZE + Vec3(0.0, 0.0, -SIZE), out, along),
        )
            .orThrow()
        return Booleans.union(Booleans.union(floor, disc).orThrow(), wall).orThrow()
    }

    private companion object {
        const val SIZE = 6.0
        const val FOOT = 0.7
        const val BEND = 40.0
        const val BALL = 0.5
        const val TILT = 10 * PI / 180

        /** Upright radii: its line on the disc lies past the foot round's on the floor, as the ball's contacts reach them. */
        const val PASSING_ONTO_UPRIGHT_FIRST = 0.84
        const val PASSING_ONTO_FOOT_FIRST = 0.6
        const val REACHING_THE_FLOOR = 0.86
        const val E = 1e-9
        const val ON = 1e-7
        val BALL_ROLLS_BETWEEN = listOf(setOf("floor", "disc"), setOf("foot", "disc"), setOf("foot", "upright"), setOf("floor", "upright"))
    }
}
