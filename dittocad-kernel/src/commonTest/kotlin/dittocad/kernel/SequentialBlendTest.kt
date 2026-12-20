package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    /**
     * Regression case 280: a 70 × 40 × 20 plate with a hole of radius 8 through its end, on (70, 20), which splits the end
     * face in two. Each piece answers to its own name as well as the face's, so the top edge beside the notch is found by
     * the piece it borders. A chamfer of both runs from the plate's corner to the hole's wall, which at depth t from the
     * end lies 20 - √(64 - t²) along the edge, and takes a triangle's width d - t there.
     */
    @Test
    fun aPieceOfAFaceACutSplitAnswersToItsOwnNameSoTheEdgesBesideTheCutAreFound() {
        val plate = Solids.box(Vec3(70.0, 40.0, 20.0), "F1").orThrow()
        val hole = Solids.cylinder(8.0, 20.0, "F2", Frame(Vec3(70.0, 20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val notched = Booleans.subtract(plate, hole).orThrow()
        val pieces = notched.faces.filter { FaceName("F1.side1") in it.origins }
        assertEquals(2, pieces.size, "the end face in two pieces: ${notched.faces.map { it.name }}")
        pieces.forEach { assertTrue(it.name in it.origins, "${it.name} answers to its own name: ${it.origins}") }
        val beside = pieces.flatMap { Blends.edgesBetween(notched, FaceName("F1.top"), it.name) }
        assertEquals(2, beside.size, "one top edge beside the notch for each piece")
        val d = 2.0
        val chamfered = Blends.chamfer(notched, beside, d, "F3").orThrow()
        val each = simpson(0.0, d) { t -> (d - t) * (20.0 - sqrt(64.0 - t * t)) }
        assertNear(
            70.0 * 40.0 * 20.0 - PI * 64.0 / 2 * 20.0 - 2 * each,
            checkedProperties(chamfered).volume,
            relative = 1e-7,
            what = "the notched plate less the two chamfers",
        )
    }

    /**
     * The same plate with every top edge chamfered 2, the arc round the notch among them (the reference case): the chamfer
     * takes, at each point of the top, 2 less its distance from the nearest edge. Along each straight edge that is d²/2
     * a millimetre, less d³/3 at each square corner the strips share; round the arc, of radius 8, d²/2 · 8 + d³/6 a
     * radian over half a turn; and where a short edge's strip and the arc's overlap, the lesser of the two taken once.
     */
    @Test
    fun everyTopEdgeOfANotchedPlateIsChamferedTheStraightOnesMeetingTheArcsInAMitre() {
        val plate = Solids.box(Vec3(70.0, 40.0, 20.0), "F1").orThrow()
        val hole = Solids.cylinder(8.0, 20.0, "F2", Frame(Vec3(70.0, 20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val notched = Booleans.subtract(plate, hole).orThrow()
        val top = notched.faces.single { it.name == FaceName("F1.top") }
        val d = 2.0
        val chamfered = Blends.chamfer(notched, top.edges, d, "F3").orThrow()
        val straight = d * d / 2 * (40.0 + 70.0 + 70.0 + 24.0) - 4 * d * d * d / 3
        val round = PI * (d * d / 2 * 8.0 + d * d * d / 6)
        // Where the strip along x = 70 below the notch and the arc's strip overlap, by the midpoint rule on a fine grid.
        val steps = 400
        val cell = d / steps
        val shared = (0 until steps).sumOf { i ->
            (0 until steps).sumOf { j ->
                val (x, y) = 70.0 - (i + 0.5) * cell to 12.0 - (j + 0.5) * cell
                val fromArc = sqrt((x - 70.0) * (x - 70.0) + (y - 20.0) * (y - 20.0)) - 8.0
                minOf(d - (70.0 - x), d - fromArc).coerceAtLeast(0.0) * cell * cell
            }
        }
        assertNear(
            70.0 * 40.0 * 20.0 - PI * 64.0 / 2 * 20.0 - straight - round + 2 * shared,
            checkedProperties(chamfered).volume,
            relative = 1e-6,
            what = "the notched plate less the chamfer round its top",
        )
    }
}
