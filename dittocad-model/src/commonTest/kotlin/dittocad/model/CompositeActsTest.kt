package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.instancing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A composite element acts with its volume as a single volume does (owner, 2026-11-25; backlog COMP-01): as a cut, an
 * add or an intersection of the volumes it meets, targets inferred and overridable. Its children build the one volume
 * it acts with: a cross of two bars here, 4 by 20 and 20 by 4 crossing in a 4 by 4 square.
 */
class CompositeActsTest {
    private fun box(width: Int, depth: Int, height: Int, x: Int = 0, z: Int = 0) = ExtrudeFeature(
        ProfileDefinition.Rectangle("$width mm", "$depth mm"),
        "$height mm",
        origin = listOf("$x mm", "0 mm", "$z mm"),
    )

    /**
     * A plate 40 by 40 by 10 (F1), and when [stacked] a second on it (F2); then a composite of two crossing bars running
     * from 10 below the plate to 30 above it, acting as [operation].
     */
    private fun crossOn(operation: Operation, stacked: Boolean = false, secondBarAt: Int = 0): Pair<Part, ElementId> {
        var part = Part().adding("plate", box(40, 40, 10)).first
        if (stacked) part = part.adding("second plate", box(40, 40, 10, z = 10)).first
        val (holding, cross) = part.addingElement("cross")
        val built = holding
            .adding("bar", box(4, 20, 40, z = -10), element = cross).first
            .adding("other bar", box(20, 4, 40, x = secondBarAt, z = -10), element = cross).first
        return built.acting(cross, operation) to cross
    }

    private fun Part.acting(element: ElementId, operation: Operation) =
        copy(elements = elements.map { if (it.id == element) it.copy(operation = operation) else it })

    private fun Evaluation.volumeOf(body: String) = MassProperties.of(solids.getValue(BodyId(body))).volume

    private fun Evaluation.clean() = assertTrue(problems.isEmpty(), "$problems")

    // The cross's area: two bars less the square they share.
    private val crossArea = 4.0 * 20.0 + 20.0 * 4.0 - 4.0 * 4.0

    @Test
    fun aCompositeCutsItsJoinedShapeOutOfAVolume() {
        val evaluation = Evaluator().evaluate(crossOn(Operation.Cut()).first)
        evaluation.clean()
        assertEquals(setOf(BodyId("F1")), evaluation.bodies.keys, "the plate is left, the cross is no volume of its own")
        assertNear(40.0 * 40.0 * 10.0 - crossArea * 10.0, evaluation.volumeOf("F1"), "the cross taken out once")
    }

    @Test
    fun aCompositeCutsBothVolumesItMeets() {
        val evaluation = Evaluator().evaluate(crossOn(Operation.Cut(), stacked = true).first)
        evaluation.clean()
        assertEquals(setOf(BodyId("F1"), BodyId("F2")), evaluation.bodies.keys)
        listOf("F1", "F2").forEach { assertNear(40.0 * 40.0 * 10.0 - crossArea * 10.0, evaluation.volumeOf(it), it) }
    }

    @Test
    fun aCompositeCutsOnlyTheVolumesListed() {
        val (part, cross) = crossOn(Operation.Cut(), stacked = true)
        val listed = part.acting(cross, Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F2")))))
        val evaluation = Evaluator().evaluate(listed)
        evaluation.clean()
        assertNear(40.0 * 40.0 * 10.0, evaluation.volumeOf("F1"), "not listed, so not cut")
        assertNear(40.0 * 40.0 * 10.0 - crossArea * 10.0, evaluation.volumeOf("F2"), "listed")
        val excluded = part.acting(cross, Operation.Cut(TargetScope(exclude = listOf(BodyId("F1")))))
        val without = Evaluator().evaluate(excluded)
        assertNear(40.0 * 40.0 * 10.0, without.volumeOf("F1"), "left out")
        assertNear(40.0 * 40.0 * 10.0 - crossArea * 10.0, without.volumeOf("F2"), "inferred")
    }

    @Test
    fun aCompositeKeepsWhatItSharesWithAVolume() {
        val evaluation = Evaluator().evaluate(crossOn(Operation.Intersect()).first)
        evaluation.clean()
        assertEquals(setOf(BodyId("F1")), evaluation.bodies.keys)
        assertNear(crossArea * 10.0, evaluation.volumeOf("F1"), "the cross where the plate is")
    }

    @Test
    fun aCompositeAddsItsVolumeToAVolume() {
        val evaluation = Evaluator().evaluate(crossOn(Operation.Add()).first)
        evaluation.clean()
        assertEquals(setOf(BodyId("F1")), evaluation.bodies.keys, "one volume, the plate's")
        val solid = evaluation.solids.getValue(BodyId("F1"))
        assertEquals(1, solid.shells.size)
        assertNear(40.0 * 40.0 * 10.0 + crossArea * 30.0, evaluation.volumeOf("F1"), "the cross above and below the plate added")
    }

    @Test
    fun movingAChildMovesTheCut() {
        val moved = Evaluator().evaluate(crossOn(Operation.Cut(), secondBarAt = 200).first)
        moved.clean()
        assertNear(40.0 * 40.0 * 10.0 - 4.0 * 20.0 * 10.0, moved.volumeOf("F1"), "the bar moved off the plate cuts it no more")
    }

    @Test
    fun aCompositeThatMeetsNothingStaysAVolumeOfItsOwnWhenItAdds() {
        val (part, cross) = crossOn(Operation.Add())
        val apart = part.copy(features = part.features.filter { it.element == cross })
        val evaluation = Evaluator().evaluate(apart)
        evaluation.clean()
        assertEquals(1, evaluation.bodies.size, "the cross, one volume")
    }

    @Test
    fun aCompositeStillMakesItsOwnVolumesWhereItSaysNothing() {
        val (part, cross) = crossOn(Operation.NewBody)
        val evaluation = Evaluator().evaluate(part)
        evaluation.clean()
        assertEquals(2, evaluation.bodies.size, "the plate and the cross, each its own")
        assertTrue(part.element(cross).operation == Operation.NewBody)
    }

    @Test
    fun aFileFromBeforeOpensAsItDid() {
        val (part) = crossOn(Operation.NewBody)
        val text = DocumentFormat.encode(Document.of(part))
        assertTrue("\"operation\"" !in text.substringAfter("\"elements\""), "a new volume is not written")
        val saved = text.replace("\"version\": ${Document.VERSION}", "\"version\": 137")
        val opened = DocumentFormat.decode(saved).parts.single()
        assertEquals(part.elements, opened.elements)
        assertEquals(Evaluator().evaluate(part).bodies.keys, Evaluator().evaluate(opened).bodies.keys)
    }

    @Test
    fun aCuttingCompositeIsSavedAndOpensCutting() {
        val (part, cross) = crossOn(Operation.Cut(TargetScope(exclude = listOf(BodyId("F1")))))
        val opened = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part.element(cross).operation, opened.element(cross).operation)
    }

    /**
     * What a composite's children act on: the volumes made inside it and no more. A cut inside a composite reaching
     * through a volume outside it leaves that volume whole; the composite acts on the volumes around it as a whole.
     */
    @Test
    fun aChildOfACompositeActsOnlyInsideIt() {
        val (holding, element) = Part().adding("plate", box(40, 40, 10)).first.addingElement("inside")
        val part = holding
            .adding("block", box(10, 10, 10, x = 100), element = element).first
            .adding(
                "cut",
                box(4, 4, 40, z = -10).copy(operation = Operation.Cut()),
                element = element,
            ).first
        val evaluation = Evaluator().evaluate(part)
        assertNear(40.0 * 40.0 * 10.0, evaluation.volumeOf("F1"), "the plate outside the composite is not cut by its child")
    }

    /**
     * An instance of a cutting composite, placed elsewhere, cuts with its source's solids carried where it is placed: those
     * added where they stand and the one tool laid out once for the cut, kept by no volume, joined or not.
     */
    @Test
    fun anInstanceOfACompositeCutsWithItsSourcesSolidsAddedWhereTheyStand() {
        listOf(true, false).forEach { joined ->
            val (part, cross) = crossOn(Operation.Cut())
            val apart = part.copy(elements = part.elements.map { if (it.id == cross) it.copy(joined = joined) else it })
            val (instanced, instance) = apart.instancing(cross, "other cross", listOf("20 mm", "20 mm", "0 mm"))
            val cutting = instanced.acting(instance, Operation.Cut())
            val before = LaidOut.count
            val evaluation = Evaluator().evaluate(cutting)
            evaluation.clean()
            assertEquals(before + 1, LaidOut.count, "the instance's one tool laid out, joined $joined")
            assertNear(40.0 * 40.0 * 10.0 - 2 * crossArea * 10.0, evaluation.volumeOf("F1"), "both crosses taken out")
        }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(kotlin.math.abs(expected - actual) < 1e-6, "$what: expected $expected, got $actual")
}
