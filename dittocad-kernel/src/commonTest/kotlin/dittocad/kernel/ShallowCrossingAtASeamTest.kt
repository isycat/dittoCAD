package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MAJOR = 5.0
private const val MINOR = 1.0
private const val TILT = 0.03

/** How far below the plane z = 0 the ring's middle lies: the plane crosses its tube a fifth of a right angle off square. */
private const val DROP = 0.937
private const val RADIUS = 3.0
private const val HEIGHT = 4.0
private val TOLERANCE = Tolerance.DEFAULT.linear

/** A ring whose axis leans a little off z, its tube crossing the plane z = 0 at a shallow angle. */
private fun ring(): Body = Solids.revolve(
    Profile(ProfileLoop.Round(Vec2(MAJOR, 0.0), MINOR)),
    Frame(Vec3(0.0, 0.0, -DROP), Vec3.X, Vec3(0.0, -sin(TILT), cos(TILT))),
    Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
    2 * PI,
    "ring",
).orThrow()

/**
 * A disc whose top lies in z = 0, its rim's seam [off] times the tolerance beside where the ring's tube crosses the
 * plane, on [side] of that curve, the rim crossing it a sixth of a turn either way ([turn]). Its rim is written [lift]
 * times the tolerance above its top, as a file's edge lies a fraction of a micron off its face.
 */
private fun disc(ring: Body, off: Double, side: Double, turn: Double, lift: Double): Body {
    val torus = ring.faces.first { it.surface is Torus }.surface as Torus
    var (low, high) = MAJOR to MAJOR + MINOR
    repeat(HALVINGS) {
        val middle = (low + high) / 2
        if (torus.signedDistance(Vec3(middle, 0.0, 0.0)) * torus.signedDistance(Vec3(low, 0.0, 0.0)) <= 0.0) high = middle else low = middle
    }
    val crossing = Vec3((low + high) / 2, 0.0, 0.0)
    val along = (Vec3.Z cross torus.normal(torus.parameters(crossing))).normalized()
    val out = (along cross Vec3.Z).normalized() * side
    val seam = crossing + out * (off * TOLERANCE)
    val inward = ((along * cos(turn) + out * sin(turn)) cross Vec3.Z).normalized()
    val exact = Solids.cylinder(
        RADIUS,
        HEIGHT,
        "disc",
        Frame(seam - inward * RADIUS - Vec3.Z * HEIGHT, inward, Vec3.Z cross inward),
    ).orThrow()
    val rim = exact.edges.single { edge -> (edge.curve as? Circle)?.let { abs(it.frame.origin.z) < HEIGHT / 2 } == true }
    val written = (rim.curve as Circle).let {
        Circle(Frame(it.frame.origin + Vec3.Z * (lift * TOLERANCE), it.frame.x, it.frame.y), it.radius)
    }
    val lifted = Edge(written, rim.start, rim.end, rim.startVertex, rim.endVertex)
    return Body(
        exact.faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === rim) Coedge(lifted, it.forward) else it }) }
            Face(face.surface, face.forward, loops, face.name)
        },
    )
}

private const val HALVINGS = 200

/**
 * A disc's rim as a file writes it, a fraction of the tolerance off its top, its seam on the top and within the
 * tolerance of a ring's tube where that crosses the top at a fifth of a right angle. Where the rim crosses the tube
 * beside its seam it is split at the seam, and the curve where tube and top meet passes the seam further off than the
 * tolerance, as far as the shallow crossing carries it: it was not stopped there, and the cut was refused, the faces
 * either side of it lying on one side or a hole of a split face lying in no region. The seam lies on both surfaces as
 * nearly as the tolerance, and the curve stops there.
 */
class ShallowCrossingAtASeamTest {
    private fun cutsCleanly(disc: Body, ring: Body) {
        val kept = Booleans.intersect(disc, ring).orThrow()
        val cut = Booleans.subtract(disc, ring).orThrow()
        listOf(kept, cut).forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
        val (whole, parts) = MassProperties.of(disc).volume to MassProperties.of(kept).volume + MassProperties.of(cut).volume
        assertTrue(abs(parts - whole) <= 1e-8 * whole, "kept and cut hold $parts of $whole")
    }

    @Test
    fun aFilesRimCrossingATubeBesideItsSeamStopsTheCurveThere() {
        val ring = ring()
        listOf(1.0, -1.0).forEach { side ->
            listOf(PI / 3, -PI / 3).forEach { turn -> cutsCleanly(disc(ring, 1.5, side, turn, -0.55), ring) }
        }
    }
}
