package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RIM = 8.0
private const val OPEN = 7.0
private const val THICK = 0.5
private const val HOLES = 8
private const val HOLE = PI / 12
private const val BY = 0.05

/**
 * A wheel whose wedge holes all reach its centre, so its spokes meet at a point on the axis, as an encoder disc's do.
 * A spoke's side moved in narrows the spoke and takes its tip back from the centre; moved out, it widens the spoke and
 * its tip comes through the centre. Either way the side's walls run on as they lie, the leaning one at the tip and the
 * curved end of the hole, and whatever else meets the moved side is met as it stands.
 */
class SpokeTipsTest {
    private val period = 2 * PI / HOLES
    private val spoke = period - HOLE

    private fun at(angle: Double, radius: Double) = Vec2(radius * cos(angle), radius * sin(angle))

    private fun wheel(): Body {
        val holes = (0 until HOLES).map { index ->
            val from = index * period - HOLE
            val path = listOf(
                Segment.LineTo(at(from, OPEN)),
                Segment.ArcTo(at(from + HOLE, OPEN), Vec2(0.0, 0.0), counterclockwise = true),
                Segment.LineTo(Vec2(0.0, 0.0)),
            )
            Solids.extrude(
                Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)),
                Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y),
                THICK + 2.0,
                "hole$index",
            )
                .orThrow()
        }
        return holes.fold(cylinder(RIM, THICK)) { made, hole -> Booleans.subtract(made, hole).orThrow() }
    }

    /** The side of the spoke from angle 0 to [spoke]: the flat face through the axis whose plane holds the x axis. */
    private fun Body.side(): Face = faces.single { face ->
        val plane = face.surface as? Plane
        plane != null && abs(plane.frame.z dot Vec3.Y) > 1.0 - 1e-12 && face.edges.all { it.midpoint.x >= -1e-9 } &&
            face.edges.any { it.midpoint.x > 1.0 }
    }

    /** The area a spoke's side moved [by] into it takes from the spoke, out to the hole's curved end run on. */
    private fun taken(by: Double): Double {
        val strip = by / 2 * sqrt(OPEN * OPEN - by * by) + OPEN * OPEN / 2 * asin(by / OPEN)
        return strip - by * by / (2 * tan(spoke))
    }

    @Test
    fun aSpokesSideMovedInTakesItsTipBackFromTheCentre() {
        val wheel = wheel()
        val before = checkedProperties(wheel).volume
        val moved = Shells.moveFace(wheel, wheel.side().name, -BY)
        assertTrue(moved is Outcome.Done, "the side moved in: $moved")
        val after = checkedProperties(moved.value).volume
        assertNear(before - taken(BY) * THICK, after, 1e-9, "the volume once the side is moved in:")
        val side = moved.value.faces.single { it.name == wheel.side().name }
        assertTrue(side.edges.all { abs(it.midpoint.y - BY) < 1e-9 }, "the side lies where it was moved to")
    }

    @Test
    fun aSpokesSideMovedOutComesThroughTheCentre() {
        val wheel = wheel()
        val before = checkedProperties(wheel).volume
        val moved = Shells.moveFace(wheel, wheel.side().name, BY)
        assertTrue(moved is Outcome.Done, "the side moved out: $moved")
        val after = checkedProperties(moved.value).volume
        val pieces = moved.value.faces.filter { wheel.side().name in it.origins }
        assertTrue(
            pieces.isNotEmpty() && pieces.all { piece ->
                piece.edges.all { abs(it.midpoint.y + BY) < 1e-9 }
            },
            "the side lies where it was moved to",
        )
        // Along its own hole the strip is added but where the spoke beyond the hole's point already holds it; past the
        // centre, at most the tip the spoke now reaches.
        val tip = BY * BY / (2 * tan(spoke))
        val strip = taken(BY) + tip - BY * BY / (2 * tan(HOLE))
        assertTrue(after - before in (strip * THICK - 1e-12)..((strip + tip) * THICK + 1e-12), "added ${after - before}")
        assertTrue(moved.value.faces.none { it.name.value.startsWith("slab") }, "no face of the slab is left of its own")
    }
}
