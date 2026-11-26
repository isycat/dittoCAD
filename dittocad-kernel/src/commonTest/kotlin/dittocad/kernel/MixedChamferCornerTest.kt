package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.Test

/**
 * Chamfers of two distances, one cut back further than the other on each edge, where a convex and a concave edge meet:
 * a step's lip and its riser's foot, chamfered together. The concave chamfer climbs over the convex one in a flat facet
 * that keeps the concave chamfer's own distances, and where the concave one cuts its riser back so far that the facet
 * would reach past the block's front, the facet is a triangle and the concave chamfer runs on to the front itself.
 */
class MixedChamferCornerTest {
    private val stepped = Booleans.union(box(40.0, 30.0, 20.0), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b)).single()

    private val lipAndFoot = listOf(edge(stepped, "box.top", "box.side0"), edge(stepped, "box.top", "step.side1"))

    /**
     * The chamfered step's volume, the lip cut back [a] on the top and [b] on the front, the foot [c] on the top and [e]
     * up the riser. With `u` out from the riser, `w` up from the top and `y` back from the front: the lip takes
     * `10ab` along its 20 mm; the foot adds its triangle `ce/2` from where the lip's plane leaves it, `y = a(1 + w/b)`,
     * back to 30 mm; and the facet adds, beyond the lip's plane, the wedge under it and the foot's plane in front of
     * the riser. There, with `q` how far past the lip's plane (1 on the plane through the edge, `y = a(1 − q + w/b)`)
     * and `t = 1 − u/c`, the facet keeps `q ≤ kt`, `k = e√(1/a² + 1/b²)`, the foot's plane `w ≤ et` and the front
     * `w ≥ b(q − 1)`: `ac ∫∫ (et + b − bq) dq dt`, the facet cut short by the front from `t = 1/(k − e/b)`.
     */
    private fun expected(a: Double, b: Double, c: Double, e: Double): Double {
        val k = e * sqrt(1 / (a * a) + 1 / (b * b))
        val turn = if (k > e / b) min(1.0, 1 / (k - e / b)) else 1.0
        val cube = { t: Double -> (e * t + b) * (e * t + b) * (e * t + b) / (6 * b * e) }
        val facet = (e * k - b * k * k / 2) * turn * turn * turn / 3 + b * k * turn * turn / 2 + cube(1.0) - cube(turn)
        return 30000.0 - 10 * a * b + c * e / 2 * (30 - a - a * e / (3 * b)) + a * c * facet
    }

    @Test
    fun aStepsLipAndFootChamferedByTwoDistancesMeetInAFacet() {
        // Of two distances, the first goes to the face whose name sorts first, or to the face named: the front before
        // the top on the lip, the top before the riser at the foot.
        for ((first, second) in listOf(1.0 to 1.0, 1.0 to 2.0, 2.0 to 1.0, 0.5 to 1.5)) {
            val body = Blends.chamfer(stepped, lipAndFoot, first, "c", second = second).orThrow()
            assertNear(expected(second, first, first, second), checkedProperties(body).volume, 1e-12, "$first x $second:")
            val alongTop = Blends.chamfer(stepped, lipAndFoot, first, "c", second = second, along = setOf(FaceName("box.top"))).orThrow()
            assertNear(expected(first, second, first, second), checkedProperties(alongTop).volume, 1e-12, "$first x $second along the top:")
        }
    }

    /**
     * A pocket's floor edges chamfered by two distances fill its corners where the chamfers' planes mitre: each edge
     * adds its triangle, and where two meet their triangles overlap by `d₁²d₂/3`, `d₁` across the floor and `d₂` up the wall.
     */
    @Test
    fun aPocketsFloorChamferedByTwoDistancesMitresAtItsCorners() {
        val pocket = Booleans.subtract(box(40.0, 30.0, 20.0), box(20.0, 10.0, 5.0, Vec3(10.0, 10.0, 15.0), "pocket")).orThrow()
        val floor = pocket.faceNamed(FaceName("pocket.bottom"))!!.edges
        for ((across, up) in listOf(1.0 to 2.0, 2.0 to 1.0)) {
            val body = Blends.chamfer(pocket, floor, across, "c", second = up).orThrow()
            val filled = across * up / 2 * 60.0 - 4 * across * across * up / 3
            assertNear(24000.0 - 1000.0 + filled, checkedProperties(body).volume, 1e-12, "$across across, $up up:")
        }
    }
}
