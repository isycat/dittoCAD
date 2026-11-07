package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Volume identities every correct Boolean satisfies, on random solids snapped to a coarse grid so faces, edges and
 * vertices coincide often: `V(A ∪ B) + V(A ∩ B) = V(A) + V(B)` and `V(A − B) = V(A) − V(A ∩ B)`.
 */
class BooleanInvariantsTest {
    private fun gridBox(random: Random, name: String): Body {
        val corner = Vec3(random.nextInt(0, 4) * 5.0, random.nextInt(0, 4) * 5.0, random.nextInt(0, 4) * 5.0)
        return box(random.nextInt(1, 4) * 5.0, random.nextInt(1, 4) * 5.0, random.nextInt(1, 4) * 5.0, corner, name)
    }

    private fun gridCylinder(random: Random, name: String): Body {
        val base = Vec3(random.nextInt(0, 5) * 5.0, random.nextInt(0, 5) * 5.0, random.nextInt(0, 4) * 5.0)
        return cylinder(random.nextInt(1, 4) * 2.5, random.nextInt(1, 4) * 5.0, Frame(base, Vec3.X, Vec3.Y), name)
    }

    private fun volume(body: Body) = if (body.isEmpty) 0.0 else MassProperties.of(body).volume

    private fun valid(outcome: Outcome<Body>, what: String): Body {
        val body = when (outcome) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> fail("$what failed: ${outcome.failure}")
        }
        val findings = BodyCheck.findings(body)
        assertTrue(findings.isEmpty(), "$what is invalid: $findings")
        return body
    }

    private fun checkIdentities(a: Body, b: Body, what: String) {
        val union = volume(valid(Booleans.union(a, b), "$what union"))
        val intersection = volume(valid(Booleans.intersect(a, b), "$what intersection"))
        val difference = volume(valid(Booleans.subtract(a, b), "$what subtraction"))
        val sum = volume(a) + volume(b)
        assertNear(sum, union + intersection, 1e-9, "$what: V(A∪B) + V(A∩B)")
        assertNear(volume(a) - intersection, difference, 1e-9, "$what: V(A−B)")
    }

    @Test
    fun gridBoxesSatisfyTheVolumeIdentities() {
        val random = Random(2026)
        repeat(CASES) { case -> checkIdentities(gridBox(random, "a"), gridBox(random, "b"), "boxes $case") }
    }

    @Test
    fun gridBoxesAndCylindersSatisfyTheVolumeIdentities() {
        val random = Random(1107)
        repeat(CASES) { case ->
            checkIdentities(gridBox(random, "a"), gridCylinder(random, "b"), "box and cylinder $case")
        }
    }

    @Test
    fun gridCylindersSatisfyTheVolumeIdentities() {
        val random = Random(1649)
        repeat(CASES) { case ->
            checkIdentities(gridCylinder(random, "a"), gridCylinder(random, "b"), "cylinders $case")
        }
    }

    @Test
    fun aBodyBooleanedWithItselfIsItself() {
        val a = cylinder(5.0, 10.0)
        assertEquals(3, valid(Booleans.union(a, a), "self union").faces.size)
        assertNear(volume(a), volume(valid(Booleans.intersect(a, a), "self intersection")))
        assertTrue(valid(Booleans.subtract(a, a), "self subtraction").isEmpty)
    }

    private companion object {
        const val CASES = 150
    }
}
