package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs

/**
 * A chamfer wider than the faces beside its edge (Difi ház_3's 0.1 mm toothed lips, chamfered 0.5 mm across facets
 * a fifth of that wide): the plane of the chamfer, between the two faces' planes the distance back from the edge, cuts
 * on across the faces beyond them, where it was refused as past the whole face.
 */
class ChamferPastNarrowFacesTest {
    private val sides = 24
    private val radius = 1.2
    private val thickness = 0.1
    private val distance = 0.5

    /** The corners of a plate shaped as a regular polygon of [sides] corners, [radius] out, round the origin. */
    private val corners = (0 until sides).map { k -> (2 * PI * k / sides).let { Vec2(radius * cos(it), radius * sin(it)) } }

    private val plate: Body = Solids.extrude(Profile.polygon(corners), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), thickness, "plate").orThrow()

    @Test
    fun aChamferWiderThanTheFacetsBesideItsEdgeCutsOnAcrossThem() {
        val corner = corners.first()
        val edge = plate.edges.filter { it.curve is Line && abs(it.midpoint.x - corner.x) < 1e-9 && abs(it.midpoint.y - corner.y) < 1e-9 }
        val made = assertIs<Outcome.Done<Body>>(Blends.chamfer(plate, edge, distance, "chamfer"), "chamfered").value
        // Across the edge the cut takes the part of the plate inside the triangle between the corner and the points the
        // distance along each side's line from it.
        val along = { next: Vec2 -> (next - corner).let { corner + it * (distance / hypot(it.x, it.y)) } }
        val removed = area(clipped(listOf(corner, along(corners[1]), along(corners.last())), corners)) * thickness
        assertNear(checkedProperties(plate).volume - removed, checkedProperties(made).volume, 1e-9, "volume")
    }

    /** [shape] clipped by the convex polygon [by], both counter-clockwise or both clockwise. */
    private fun clipped(shape: List<Vec2>, by: List<Vec2>): List<Vec2> = by.indices.fold(shape) { left, k ->
        val (a, b) = by[k] to by[(k + 1) % by.size]
        val side = { p: Vec2 -> (b - a) cross (p - a) }
        left.indices.flatMap { i ->
            val (p, q) = left[i] to left[(i + 1) % left.size]
            val (sp, sq) = side(p) to side(q)
            listOfNotNull(p.takeIf { sp >= 0.0 }, (p + (q - p) * (sp / (sp - sq))).takeIf { (sp >= 0.0) != (sq >= 0.0) })
        }
    }

    private fun area(polygon: List<Vec2>): Double = abs((polygon + polygon.first()).zipWithNext { a, b -> a cross b }.sum()) / 2
}
