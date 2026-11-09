package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test

/** Blends on a body earlier blends have rounded, meeting their faces at corners. */
class SequentialBlendTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val n = 2000
        val h = (to - from) / n
        return h / 3 * (f(from) + f(to) + (1 until n).sumOf { (if (it % 2 == 1) 4 else 2) * f(from + it * h) })
    }

    /**
     * A 60 × 40 × 20 box with its front and right top edges filleted 6 mm, then its back and left top edges chamfered
     * 4 mm (the script thread's case). Each chamfer runs on past where the fillet cut its edge short until the fillet's
     * cylinder drops under it: at x past the fillet, the chamfer's triangle is cut at the cylinder's height h, so it
     * takes (h − 16)² / 2 there. The two chamfers mitre at the back left corner, overlapping by d³ / 3.
     */
    @Test
    fun aChamferEndsWhereAnEarlierFilletsCylinderDropsUnderIt() {
        val (r, d) = 6.0 to 4.0
        val box = Solids.box(Vec3(60.0, 40.0, 20.0), "F1").orThrow()
        val rounded = Blends.fillet(box, edge(box, "F1.top", "F1.side0") + edge(box, "F1.top", "F1.side1"), r, "F2").orThrow()
        val chamfered = Blends.chamfer(
            rounded,
            edge(rounded, "F1.top", "F1.side2") + edge(rounded, "F1.top", "F1.side3"),
            d,
            "F3",
        ).orThrow()
        val section = r * r * (1 - PI / 4)
        val fillets = section * (60.0 + 40.0) - (5.0 / 3.0 - PI / 2) * r * r * r
        val past = simpson(0.0, sqrt(r * r - (r - d) * (r - d))) { t -> (sqrt(r * r - t * t) - (r - d)).let { it * it / 2 } }
        val chamfers = d * d / 2 * ((60.0 - r) + (40.0 - r)) + 2 * past - d * d * d / 3
        assertNear(
            60.0 * 40.0 * 20.0 - fillets - chamfers,
            checkedProperties(chamfered).volume,
            relative = 1e-7,
            what = "the box less the fillets and the chamfers",
        )
    }
}
