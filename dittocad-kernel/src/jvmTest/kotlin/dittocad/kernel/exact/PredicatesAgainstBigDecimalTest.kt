package dittocad.kernel.exact

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.math.BigDecimal
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compares every predicate's sign with arbitrary-precision arithmetic on inputs chosen to defeat the float filter. */
class PredicatesAgainstBigDecimalTest {
    private fun exact(value: Double) = BigDecimal(value)

    private fun orient2dReference(a: Vec2, b: Vec2, c: Vec2): Int {
        val left = (exact(a.x) - exact(c.x)) * (exact(b.y) - exact(c.y))
        val right = (exact(a.y) - exact(c.y)) * (exact(b.x) - exact(c.x))
        return (left - right).signum()
    }

    private fun orient3dReference(a: Vec3, b: Vec3, c: Vec3, d: Vec3): Int {
        val rows = listOf(a, b, c).map {
            listOf(
                exact(it.x) - exact(d.x),
                exact(it.y) - exact(d.y),
                exact(it.z) - exact(d.z),
            )
        }
        val (r0, r1, r2) = rows
        val determinant = r0[0] *
            (r1[1] * r2[2] - r1[2] * r2[1]) -
            r0[1] *
            (r1[0] * r2[2] - r1[2] * r2[0]) +
            r0[2] *
            (r1[0] * r2[1] - r1[1] * r2[0])
        return determinant.signum()
    }

    private fun inCircleReference(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Int {
        val rows = listOf(a, b, c).map {
            val x = exact(it.x) - exact(d.x)
            val y = exact(it.y) - exact(d.y)
            listOf(x, y, x * x + y * y)
        }
        val (r0, r1, r2) = rows
        val determinant = r0[0] *
            (r1[1] * r2[2] - r1[2] * r2[1]) -
            r0[1] *
            (r1[0] * r2[2] - r1[2] * r2[0]) +
            r0[2] *
            (r1[0] * r2[1] - r1[1] * r2[0])
        return determinant.signum()
    }

    private fun nearCollinear(random: Random): Triple<Vec2, Vec2, Vec2> {
        val a = Vec2(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
        val b = Vec2(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
        val t = random.nextDouble()
        val c = a + (b - a) * t
        val nudged = Vec2(
            c.x + Math.ulp(c.x) * random.nextInt(-2, 3),
            c.y + Math.ulp(c.y) * random.nextInt(-2, 3),
        )
        return Triple(a, b, nudged)
    }

    @Test
    fun orient2dMatchesExactArithmeticOnNearCollinearPoints() {
        val random = Random(7)
        repeat(20_000) {
            val (a, b, c) = nearCollinear(random)
            assertEquals(orient2dReference(a, b, c), Predicates.orient2d(a, b, c), "$a $b $c")
        }
    }

    @Test
    fun orient3dMatchesExactArithmeticOnNearCoplanarPoints() {
        val random = Random(11)
        fun point() = Vec3(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
        repeat(20_000) {
            val a = point()
            val b = point()
            val c = point()
            val s = random.nextDouble()
            val t = random.nextDouble()
            val d = a + (b - a) * s + (c - a) * t
            val nudged = d.copy(z = d.z + Math.ulp(d.z) * random.nextInt(-2, 3))
            assertEquals(orient3dReference(a, b, c, nudged), Predicates.orient3d(a, b, c, nudged), "$a $b $c $nudged")
        }
    }

    @Test
    fun inCircleMatchesExactArithmeticOnNearCocircularPoints() {
        val random = Random(13)
        repeat(20_000) {
            val center = Vec2(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
            val radius = random.nextDouble(0.1, 2.0)
            val angles = List(4) { random.nextDouble(0.0, 2.0 * Math.PI) }.sorted()
            val (a, b, c, d) = angles.map { center + Vec2(cos(it), sin(it)) * radius }
            assertEquals(inCircleReference(a, b, c, d), Predicates.inCircle(a, b, c, d), "$a $b $c $d")
        }
    }

    /**
     * Points near one another and far from the origin differ by doubles with nothing lost, where the exact test takes
     * the differences' own determinant: a mesh's points, a grid's corners among them, which lie on one circle exactly.
     */
    @Test
    fun inCircleMatchesExactArithmeticOnPointsNearOneAnother() {
        val random = Random(17)
        repeat(20_000) {
            val corner = Vec2(random.nextDouble(100.0, 1000.0), random.nextDouble(-1000.0, -100.0))
            val (width, height) = random.nextDouble(0.001, 0.5) to random.nextDouble(0.001, 0.5)
            val (a, b, c, d) = listOf(Vec2(0.0, 0.0), Vec2(width, 0.0), Vec2(width, height), Vec2(0.0, height)).map { corner + it }
            val nudged = Vec2(d.x + Math.ulp(d.x) * random.nextInt(-2, 3), d.y + Math.ulp(d.y) * random.nextInt(-2, 3))
            assertEquals(inCircleReference(a, b, c, nudged), Predicates.inCircle(a, b, c, nudged), "$a $b $c $nudged")
        }
    }

    /**
     * Three points near one another and far from the origin, all but in line: the exact test takes the cross product of
     * their differences, which lose nothing, where it took six products of the points as they stand.
     */
    @Test
    fun orient2dMatchesExactArithmeticOnPointsNearOneAnother() {
        val random = Random(19)
        repeat(20_000) {
            val corner = Vec2(random.nextDouble(100.0, 1000.0), random.nextDouble(-1000.0, -100.0))
            val (a, b) = corner to corner + Vec2(random.nextDouble(0.001, 0.5), random.nextDouble(0.001, 0.5))
            val c = a + (b - a) * random.nextDouble()
            val nudged = Vec2(c.x + Math.ulp(c.x) * random.nextInt(-2, 3), c.y + Math.ulp(c.y) * random.nextInt(-2, 3))
            assertEquals(orient2dReference(a, b, nudged), Predicates.orient2d(a, b, nudged), "$a $b $nudged")
        }
    }

    @Test
    fun theFloatFilterAloneWouldGetTheseWrong() {
        val a = Vec2(0.5, 0.5)
        val b = Vec2(12.0, 12.0)
        val c = Vec2(24.0, 24.0)
        val wrong = (0 until 256).count { index ->
            val p = Vec2(0.5 + index % 16 * Math.ulp(0.5), 0.5 + index / 16 * Math.ulp(0.5))
            val naive = (b.x - p.x) * (c.y - p.y) - (b.y - p.y) * (c.x - p.x)
            val truth = orient2dReference(p, b, c)
            assertEquals(truth, Predicates.orient2d(p, b, c))
            sign(naive).toInt() != truth
        }
        assertTrue(wrong > 0, "these inputs no longer exercise the exact path")
        assertEquals(0, Predicates.orient2d(a, b, c))
    }
}
