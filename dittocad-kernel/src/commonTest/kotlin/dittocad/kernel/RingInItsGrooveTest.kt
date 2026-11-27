package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MAJOR = 5.6
private const val MINOR = 1.0

/** Where the groove's halves part, off where the ring's own circles start. */
private const val PARTED = 0.3

/**
 * An O-ring in a groove of its own torus, as the RC buggy's drive hexes hold theirs: the groove is written in pieces of
 * the torus, each over part of the turn about its axis, and the ring is one whole torus. The ring is cut where it is
 * widest and narrowest ([dittocad.kernel.topology.tilesOf]), and those circles lie on the groove's pieces all along, so
 * nothing they cross told where they leave a piece: each was laid whole round a piece that holds half of it, and the
 * pair was refused as "rings of a split face do not bound a band". Here the ring meets itself written in two halves,
 * parted off where its circles start.
 */
class RingInItsGrooveTest {
    private val ring = Body(listOf(Face(Torus(Frame.WORLD, MAJOR, MINOR), true, emptyList(), FaceName("ring"))))

    /** Half the ring's torus, turned from [from] about the z axis. */
    private fun half(from: Double): Body = Solids.revolve(
        Profile.circle(MINOR, Vec2(MAJOR, 0.0)),
        Frame(Vec3.ZERO, Vec3(cos(from), sin(from), 0.0), Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        PI,
        "half",
    ).orThrow()

    /** The ring again, written as two halves of its torus, each over half the turn about its axis. */
    private val halves = Body(listOf(PARTED, PARTED + PI).map { from -> half(from).faces.single { it.surface is Torus } })

    @Test
    fun aRingMeetsItselfWrittenInHalves() {
        val met = Booleans.intersect(halves, ring).let { assertIs<Outcome.Done<Body>>(it, "the ring meets its halves: $it") }
        assertTrue(!met.value.isEmpty, "the ring and its halves are one")
    }

    @Test
    fun aRingLessItsHalvesIsNothing() {
        val left = Booleans.subtract(ring, halves).let { assertIs<Outcome.Done<Body>>(it, "the halves are taken from the ring: $it") }
        assertTrue(left.value.isEmpty, "nothing of the ring is left")
    }
}
