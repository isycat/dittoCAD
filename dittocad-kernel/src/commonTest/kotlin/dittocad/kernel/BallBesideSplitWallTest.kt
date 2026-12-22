package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BallReach
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val DEEP = 20.0
private const val HIGH = 10.0
private const val ROUND = 2.0

/**
 * A ball where three rounds meet, one of them running along a wall a hole parts into two faces on one plane, so that a
 * side of that round is both pieces ([Round.sides]), as the nozzle case's floor round runs along a wall its holes part
 * into six. The ball touches the parted wall at one point, the same for both pieces: it rounds the corner of three
 * faces, standing from it as a ball at any square corner does, and moving it resizes its chain.
 */
class BallBesideSplitWallTest {
    @Test
    fun aBallBesideAPartedWallRoundsThreeFaces() {
        val block = Solids.box(Vec3(LONG, DEEP, HIGH), "a").orThrow()
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        val rounded = Blends.fillet(
            block,
            block.edges.filter {
                it.startVertex === corner || it.endVertex === corner
            },
            ROUND,
            "r",
        ).orThrow()
        val hole = Solids.cylinder(0.8, HIGH + 2.0, "hole", Frame(Vec3(10.0, DEEP, -1.0), Vec3.X, Vec3.Y)).orThrow()
        // Bored through from bottom to top, the hole parts the wall y = DEEP in two.
        val bored = Booleans.subtract(rounded, hole).orThrow()
        val pieces = bored.faces.filter { it.surface is Plane && abs(it.surface.signedDistance(Vec3(5.0, DEEP, 5.0))) <= 1e-9 }
        assertTrue(pieces.size == 2, "the hole parts the wall in two, found ${pieces.size} pieces")
        val wall = rounded.faces.single { it.surface is Plane && abs(it.surface.signedDistance(Vec3(5.0, DEEP, 5.0))) <= 1e-9 }.name
        // The rounds as read on the block, the parted wall's two pieces each a side where the whole wall was.
        val parted = pieces.map { it.name }.toSet()
        val side = { names: Set<FaceName> -> if (wall in names) names - wall + parted else names }
        val chain = Rounds.of(rounded).map { Round(it.face, side(it.sides.first) to side(it.sides.second), it.arc, it.rails, it.chain) }
        val ball = rounded.faces.single { it.surface is Sphere }
        val contact = BallReach.of(ball, ball.surface as Sphere, chain.filter { ball.name in it.chain }, bored, Tolerance.DEFAULT)
        assertNotNull(contact, "the ball beside the parted wall rounds no corner of three faces")
        assertNear(sqrt(3.0) - 1.0, contact.reach, what = "the ball's middle stands from the square corner, for each unit of radius:")
    }
}
