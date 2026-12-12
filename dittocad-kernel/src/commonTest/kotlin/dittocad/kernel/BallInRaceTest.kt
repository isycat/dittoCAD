package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.reimprinted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private const val TRACK = 4.75
private const val BALL = 1.1
private const val BALLS = 10
private const val VOLUME = 1e-6

/**
 * A bearing whose balls sit in a channel of their own radius, as the RC buggy file's small bearings are written: the
 * cavity between the rings is a ring of the balls' radius, and each ball, one whole face of its sphere, lies on its
 * wall all round the band where they meet. Every point a ball was sampled at lay on the cavity's wall, the cavity
 * was not counted as holding it, and two balls of each such bearing were found inside out. A ball is told held by a
 * point a little way into it, and none is inside out, however its sphere is turned.
 */
class BallInRaceTest {
    private fun ball(at: Vec3, frame: (Vec3) -> Frame, index: Int) =
        Face(Sphere(frame(at), BALL), true, emptyList(), FaceName("ball $index"))

    private fun bearing(frame: (Vec3) -> Frame): Body {
        val block = Solids.box(Vec3(20.0, 20.0, 6.0), "rings", Frame(Vec3(-10.0, -10.0, -3.0), Vec3.X, Vec3.Y)).orThrow()
        val channel = Face(Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), TRACK, BALL), false, emptyList(), FaceName("channel"))
        val balls = (0 until BALLS).map { index ->
            val angle = 2 * PI * index / BALLS
            ball(Vec3(TRACK * cos(angle), TRACK * sin(angle), 0.0), frame, index)
        }
        return Body(block.faces + channel + balls)
    }

    private fun insideOut(body: Body) = BodyCheck.findings(body).map { it.message }

    @Test
    fun ballsUpright() = assertEquals(emptyList(), insideOut(bearing { Frame(it, Vec3.X, Vec3.Y) }))

    @Test
    fun ballsTurnedAlongTheTrack() = assertEquals(emptyList(), insideOut(bearing { Frame(it, it.normalized(), Vec3.Z) }))

    @Test
    fun ballsTurnedAcrossTheTrack() = assertEquals(emptyList(), insideOut(bearing { Frame(it, Vec3.Z, Vec3.Z.cross(it).normalized()) }))

    /** A ring's flat side dragged: the balls, each a face with no edges, are passed over, never asked for an edge. */
    @Test
    fun aRingsSideMovesBesideItsBalls() {
        val body = bearing { Frame(it, Vec3.X, Vec3.Y) }
        val top = body.faces.single { face -> (face.surface as? Plane)?.let { face.normalAt(face.edges.first().midpoint).z > 0.5 } == true }
        val moved = Shells.shiftFace(body, top.name, Vec3(0.0, 0.0, 0.5)).orThrow()
        assertEquals(body.faces.size, moved.faces.size, "the same faces")
    }

    /**
     * A ring's flat side carried by the cells that meet anew round it ([reimprinted]), as a drag the plain shift does
     * not answer is: the faces lying flush beside it are looked for among every face, the balls with them, and a ball,
     * a face with no edges, has no edge to judge it at and touches nothing (the RC buggy's bearings: about 200 drags
     * stopped on "List is empty").
     */
    @Test
    fun aRingsSideCarriedAnewBesideItsBallsAsksNoBallForAnEdge() {
        val body = bearing { Frame(it, Vec3.X, Vec3.Y) }
        val top = body.faces.single { face -> (face.surface as? Plane)?.let { face.normalAt(face.edges.first().midpoint).z > 0.5 } == true }
        val moved = assertNotNull(reimprinted(body, top, Vec3(0.0, 0.0, 0.5), Tolerance.DEFAULT), "the side carried")
        assertEquals(body.faces.size, moved.faces.size, "the same faces")
    }

    /**
     * A box cut through a ball and the channel it lies in, its face across both where the ball's rim on that face touches
     * the channel's at two points no edge ends at. The ball's piece inside the box is a hole of the channel's band there,
     * touching its outline: it was found in no region. Cut and kept make up the bearing, and the cut is sound.
     */
    @Test
    fun aBoxCutThroughABallAndItsChannel() {
        val body = bearing { Frame(it, Vec3.X, Vec3.Y) }
        val whole = body.properties.volume
        listOf(0.0, 1.0).forEach { off ->
            val cutter = Solids.box(Vec3(1.0, 1.0, 1.0), "cutter", Frame(Vec3(TRACK + off, -0.5, -0.5), Vec3.X, Vec3.Y)).orThrow()
            val cut = Booleans.subtract(body, cutter).orThrow()
            val kept = Booleans.intersect(body, cutter).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(cut, listOf(body, cutter), Tolerance.DEFAULT).map { it.message }, "cut $off")
            assertNear(whole, cut.properties.volume + kept.properties.volume, VOLUME, "cut and kept $off:")
        }
    }
}
