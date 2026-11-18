package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Pieces a turn: an eighth of a piece over a whole number, so each turn's spread lies half a step of it from the last's. */
private const val PER_TURN = 12.125
private const val PIECES = 49
private const val RADIUS = 7.0
private const val PITCH = 0.4
private const val ROUND = 0.1

/** How far out past the round's high side the point lies, and where along it: the turn above's spread lies square over it. */
private const val OUT = 0.3
private const val ALONG = 20.0 - PER_TURN

private const val READ_ACROSS = 40
private const val READ_ALONG = 4000
private const val FOUND_WITHIN = 1e-6

/** What brings a cubic's control points at the angles of a circle out to it. */
private val SWELL = 3.0 / (2.0 + cos(2 * PI / PER_TURN))

/**
 * The round at a thread's root, a tenth of a millimetre, winding about z: across it a half circle from the flank below
 * out to the flank above, both its sides heading out from the axis, the turn above's low side [PITCH] up the axis.
 */
private fun threadRoot(): BSplineSurface {
    val across = listOf(ROUND to 0.0, 0.0 to 0.0, 0.0 to ROUND, 0.0 to 2 * ROUND, ROUND to 2 * ROUND)
    val net = across.map { (out, up) ->
        (0 until PIECES + 3).map { j ->
            val angle = 2 * PI * j / PER_TURN
            Vec3((RADIUS + out) * SWELL * cos(angle), (RADIUS + out) * SWELL * sin(angle), up + PITCH * j / PER_TURN)
        }
    }
    val weights = listOf(1.0, sqrt(0.5), 1.0, sqrt(0.5), 1.0).map { w -> List(PIECES + 3) { w } }
    return BSplineSurface(2, 3, listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0), cubicKnots(PIECES), net, weights)
}

/**
 * A point a little way past the high side of a thread's root round is nearest that side, though the nearest of the
 * spread lies on the turn above. A search from beside the side heads out past it further than a step of the spread,
 * and was dropped as one another start reaches: none lies out there. The nearest was taken on the turn above, a
 * curve's point could not be settled on there, and a file's spring seat was refused against its shock's body.
 */
class NearestPastASideTest {
    @Test
    fun aPointPastAThreadRootsSideIsNearestTheSide() {
        val root = threadRoot()
        val side = Vec2(1.0, ALONG)
        val p = root.point(side) + root.derivatives(side).first.normalized() * OUT
        val found = root.point(root.parameters(p)).distanceTo(p)
        val span = root.spanV
        val least = (0..READ_ACROSS).minOf { i ->
            (0..READ_ALONG).minOf { j ->
                root.point(Vec2(i.toDouble() / READ_ACROSS, span.start + (span.endInclusive - span.start) * j / READ_ALONG)).distanceTo(p)
            }
        }
        assertTrue(found <= least + FOUND_WITHIN, "from $p the nearest found lies $found off, the round comes within $least")
    }
}
