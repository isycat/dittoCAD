package dittocad.model

import dittocad.code.kotlin.KotlinScripts
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Kernel operations as script nodes: a script rounds, bevels, hollows and tilts what it builds, `box(...).fillet(2.mm)`,
 * picking faces by the tail of their names, each checked against a hand-worked volume.
 */
class CodeKernelOpsTest {
    private val scripts = KotlinScripts()

    private fun volumeOf(source: String): Double {
        val (part, code) = Part().adding("made", CodeFeature(source))
        val evaluation = Evaluator(scripts = scripts).evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val body = evaluation.solids.getValue(BodyId("$code/made"))
        assertTrue(BodyCheck.findings(body).isEmpty(), "${BodyCheck.findings(body)}")
        return MassProperties.of(body).volume
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aScriptChamfersACylindersRim() {
        val volume = volumeOf("""val made by volume(cylinder(10.mm, 20.mm).chamfer(2.mm, "top"))""")
        assertNear(PI * (100.0 * 20.0 - (10.0 * 4.0 - 8.0 / 3.0)), volume, "a cone ring cut off the top rim")
    }

    @Test
    fun aScriptFilletsEveryEdgeOfABox() {
        val volume = volumeOf("""val made by volume(box(20.mm, 20.mm, 10.mm).fillet(2.mm))""")
        val (a, b, c) = listOf(16.0, 16.0, 6.0)
        val steiner = a * b * c + 2 * 2.0 * (a * b + a * c + b * c) + PI * 4.0 * (a + b + c) + 4.0 / 3.0 * PI * 8.0
        assertNear(steiner, volume, "the box rounded all over, by Steiner's formula on its inner box")
    }

    @Test
    fun aScriptsBlendOfSize0AndDraftOfNoAngleAndShellWithNoRoomLeaveTheBoxAsItIs() {
        listOf("fillet(0.mm)", "chamfer(0.mm)", """draft(0.deg, "side0")""", "shell(5.mm)").forEach { edit ->
            assertNear(20.0 * 20.0 * 10.0, volumeOf("val made by volume(box(20.mm, 20.mm, 10.mm).$edit)"), edit)
        }
    }

    @Test
    fun aScriptShellsABoxOpenAtItsTop() {
        val volume = volumeOf("""val made by volume(box(20.mm, 20.mm, 10.mm).shell(2.mm, "top"))""")
        assertNear(20.0 * 20.0 * 10.0 - 16.0 * 16.0 * 8.0, volume, "walls of 2 mm, open at the top")
        val closed = volumeOf("""val made by volume(box(20.mm, 20.mm, 10.mm).shell(2.mm))""")
        assertNear(20.0 * 20.0 * 10.0 - 16.0 * 16.0 * 6.0, closed, "closed all round")
    }

    @Test
    fun aScriptDraftsABoxesSides() {
        val volume = volumeOf(
            """val made by volume(box(40.mm, 30.mm, 20.mm).draft(5.deg, "side0", "side1", "side2", "side3"))""",
        )
        val t = kotlin.math.tan(5 * PI / 180)
        val slice = { z: Double -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        // Simpson's rule, exact for a quadratic.
        assertNear(20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0)), volume, "narrowing upwards from the XY plane")
    }

    @Test
    fun aPickThatNamesNoFaceIsTheFeaturesProblem() {
        val (part, code) = Part().adding("made", CodeFeature("""val made by volume(box(10.mm, 10.mm, 5.mm).shell(2.mm, "lid"))"""))
        val evaluation = Evaluator(scripts = scripts).evaluate(part)
        val problem = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[code]).problem
        assertTrue("lid" in problem.message, problem.message)
    }
}
