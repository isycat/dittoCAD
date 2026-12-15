package dittocad.bench

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.instancingPart
import kotlin.math.PI
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkedCasesTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "8 mm"), "4 mm")
    private val source = Part(name = "Plate").adding("plate", plate).first
    private val document = Document.of(source).instancingPart(source.id, "Copy", Transform.translation(Vec3.X * 30.0)).first
    private val runner = Running(document, Evaluator(), HUNG_LEAST_MS)
    private val drag = FaceMoveCorpus.Case(0, "Copy", "F1.top", "Plane", 1.0, null, 0, true, emptyMap())

    private fun volumes(case: FaceMoveCorpus.Case): Pair<Double, Double> {
        val line = runner.line(case)
        assertEquals("OK", line[1], line.toString())
        return line[4] as Double to line[5] as Double
    }

    private fun checkBoth(case: FaceMoveCorpus.Case, expected: Double) {
        val copy = volumes(case)
        assertEquals(volumes(case.copy(part = source.name)), copy)
        assertEquals(320.0, copy.first, copy.first.ulp)
        assertEquals(expected, copy.second, expected.ulp)
    }

    @Test
    fun aDragOfTheCopyIncreasesTheThickness() = checkBoth(drag, 400.0)

    @Test
    fun aFilletOnTheCopyRemovesMaterial() {
        val round = drag.copy(op = FaceMoveCorpus.CREATE, other = "F1.side0")
        checkBoth(round, 320.0 - 10.0 * (1.0 - PI / 4))
    }
}
