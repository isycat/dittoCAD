package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The rims of many holes blended at once, on the plate of regression case 276: 8 mm a hole long, 20 wide and 10 thick,
 * holes of 3 mm radius 8 mm apart along its middle, 2 mm of plate between one rim and the next. Blended 1 mm, each
 * rim's blend meets its neighbour's at one point and the swept blend has no room: every rim was then cut by two
 * Booleans of the whole plate, and a plate of forty holes took seconds. The rims' rings are one tool now, cut in one
 * Boolean, so the Booleans do not grow with the holes, and the pairs of faces looked at grow in step with them.
 */
class CrowdedRimsTest {
    private fun plate(holes: Int): Body = (0 until holes).fold(box(holes * 8.0 + 2.0, 20.0, 10.0)) { body, index ->
        val at = Vec3(5.0 + 8.0 * index, 10.0, -10.0)
        Booleans.subtract(body, cylinder(RADIUS, 30.0, Frame(at, Vec3.X, Vec3.Y), "hole$index")).orThrow()
    }

    /** What a chamfer of [size] takes of one rim: its triangle turned round the hole. */
    private fun chamfered(size: Double) = PI * size * size * (RADIUS + size / 3.0)

    /** What a fillet of [size] takes of one rim: the corner beyond its quarter circle turned round the hole. */
    private fun filleted(size: Double): Double {
        val area = size * size * (1.0 - PI / 4.0)
        val out = size * (10.0 - 3.0 * PI) / (3.0 * (4.0 - PI))
        return 2.0 * PI * (RADIUS + out) * area
    }

    private class Work(val booleans: Long, val pairs: Long)

    /** The rims of a plate of [holes] holes blended [size], held against the formula, with the work it took. */
    private fun blended(holes: Int, size: Double, round: Boolean): Work {
        val body = plate(holes)
        val rims = body.edges.filter { it.curve is Circle }
        val (runs, pairs) = BooleanWork.runs to BooleanWork.pairs
        val made = if (round) Blends.fillet(body, rims, size, "f") else Blends.chamfer(body, rims, size, "c")
        val work = Work(BooleanWork.runs - runs, BooleanWork.pairs - pairs)
        val what = "${if (round) "fillet" else "chamfer"} $size on $holes holes"
        val taken = rims.size * (if (round) filleted(size) else chamfered(size))
        val blended = assertIs<Outcome.Done<Body>>(made, "$what: $made").value
        assertNear(checkedProperties(body).volume - taken, checkedProperties(blended).volume, relative = 1e-8, what = what)
        return work
    }

    /**
     * Roomy, 0.5 mm: swept, with no Boolean at all. Touching, 1 mm: every other rim in one Boolean and the rest in a
     * second, so each ring ends on the corner where its neighbour's touches it. Each by the formula, and the same two
     * Booleans for ten holes as for forty.
     */
    @Test
    fun rimsBlendedTillTheyTouchAreCutInTwoBooleansHoweverMany() {
        listOf(false, true).forEach { round ->
            listOf(0.5 to 0L, 1.0 to 2L).forEach { (size, most) ->
                val work = listOf(10, 20, 40).map { holes -> blended(holes, size, round) }
                val said = "${if (round) "fillet" else "chamfer"} $size: " + work.map { "${it.booleans} Booleans, ${it.pairs} pairs" }
                assertTrue(work.all { it.booleans <= most }, said)
                // The pairs looked at grow with the rims, four times the rims for four times the pairs, and not with rims times faces.
                assertTrue(work[2].pairs <= 5 * work[0].pairs, said)
            }
        }
    }

    /**
     * Chamfers of neighbouring rims that pass through each other, 1.5 mm on rims 2 mm apart, are cut the same way: two
     * Booleans, and what is left is the plate less each rim's chamfer, counted once where two of them share it.
     */
    @Test
    fun chamfersOfRimsThatRunIntoEachOtherAreCutInTwoBooleansHoweverMany() {
        val work = listOf(10, 20, 40).map { holes ->
            val body = plate(holes)
            val rims = body.edges.filter { it.curve is Circle }
            val (runs, pairs) = BooleanWork.runs to BooleanWork.pairs
            val made = Blends.chamfer(body, rims, 1.5, "c")
            val done = Work(BooleanWork.runs - runs, BooleanWork.pairs - pairs)
            val blended = assertIs<Outcome.Done<Body>>(made, "$holes holes: $made").value
            val volume = checkedProperties(blended).volume
            val (whole, apart) = checkedProperties(body).volume to rims.size * chamfered(1.5)
            // Less than the plate less every chamfer whole, by what neighbours share; more than the plate less twice that.
            assertTrue(volume > whole - apart && volume < whole - 0.9 * apart, "$holes holes: $volume of $whole less $apart")
            done
        }
        val said = "chamfer 1.5: " + work.map { "${it.booleans} Booleans, ${it.pairs} pairs" }
        assertTrue(work.all { it.booleans <= 2 }, said)
        assertTrue(work[2].pairs <= 5 * work[0].pairs, said)
    }

    /**
     * Fillets of neighbouring rims that pass through each other, 1.5 mm on rims 2 mm apart, are cut as the chamfers
     * are: two Booleans, each rim's ring made from the plate as it was, so the two fillets meet in a ridge where their
     * tori cross and neither eats into the other; what is left is the plate less each rim's fillet, counted once where
     * two of them share it. They were refused, the curve the tori meet in once taking minutes to follow.
     */
    @Test
    fun filletsOfRimsThatRunIntoEachOtherAreCutInTwoBooleansHoweverMany() {
        val work = listOf(10, 20, 40).map { holes ->
            val body = plate(holes)
            val rims = body.edges.filter { it.curve is Circle }
            val (runs, pairs) = BooleanWork.runs to BooleanWork.pairs
            val made = Blends.fillet(body, rims, 1.5, "f")
            val done = Work(BooleanWork.runs - runs, BooleanWork.pairs - pairs)
            val blended = assertIs<Outcome.Done<Body>>(made, "$holes holes: $made").value
            val volume = checkedProperties(blended).volume
            val (whole, apart) = checkedProperties(body).volume to rims.size * filleted(1.5)
            assertTrue(volume > whole - apart && volume < whole - 0.9 * apart, "$holes holes: $volume of $whole less $apart")
            done
        }
        val said = "fillet 1.5: " + work.map { "${it.booleans} Booleans, ${it.pairs} pairs" }
        assertTrue(work.all { it.booleans <= 2 }, said)
        assertTrue(work[2].pairs <= 5 * work[0].pairs, said)
    }

    /**
     * Every edge of the plate blended with its rims, the size at which the rims' blends touch: built, by the formula,
     * with the same Booleans however many the holes. It is the element regression case 276's plate was given, which took
     * seconds.
     */
    @Test
    fun everyEdgeOfACrowdedPlateIsBlendedInTheSameBooleansHoweverMany() {
        listOf(false, true).forEach { round ->
            val work = listOf(10, 20, 40).map { holes ->
                val body = plate(holes)
                val (runs, pairs) = BooleanWork.runs to BooleanWork.pairs
                val made = if (round) Blends.fillet(body, body.edges, 1.0, "f") else Blends.chamfer(body, body.edges, 1.0, "c")
                val done = Work(BooleanWork.runs - runs, BooleanWork.pairs - pairs)
                val blended = assertIs<Outcome.Done<Body>>(made, "$holes holes: $made").value
                // The plate's own twelve edges, a prism along each, less what three of them share at each of eight corners.
                val straight = 4 * (holes * 8.0 + 2.0) + 4 * 20.0 + 4 * 10.0
                val taken = if (round) {
                    2 * holes * filleted(1.0) + (1.0 - PI / 4.0) * straight - 8 * (2.0 - 7.0 * PI / 12.0)
                } else {
                    2 * holes * chamfered(1.0) + 0.5 * straight - 8 * 0.75
                }
                assertNear(
                    checkedProperties(body).volume - taken,
                    checkedProperties(blended).volume,
                    relative = 1e-8,
                    what = "$holes holes",
                )
                done
            }
            val said = "${if (round) "fillet" else "chamfer"} on every edge: " + work.map { "${it.booleans} Booleans, ${it.pairs} pairs" }
            assertTrue(work.all { it.booleans == work[0].booleans }, said)
            assertTrue(work[2].pairs <= 5 * work[0].pairs, said)
        }
    }

    private companion object {
        const val RADIUS = 3.0
    }
}
