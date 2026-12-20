package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.alone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 635. Grouping any
 * run of the rows the elements panel lists, as Group does, changes no geometry and makes nothing fail; a face edited in
 * place, shown in its volume's row, goes with it.
 */
class GroupChangesNothingTest {
    /** A plate, its top cut down 2 mm in place, a fillet and a shell of it after, and a block. */
    private fun part(): Part {
        val (plate, p) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"))
        return plate.adding("cut", FaceMoveFeature(FaceReference("$p.top"), "-2 mm")).first
            .adding("Fillet", BlendFeature(emptyList(), "1 mm", faces = listOf(FaceReference("$p.side0")))).first
            .adding("Shell", ShellFeature("1 mm", open = listOf(FaceReference("$p.top")))).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
            ).first
    }

    /**
     * The reference case (references kept when grouping): inside an element, a plate with its
     * top cut down and then turned in place, two fillets of it suppressed after, a shell, and a block.
     */
    private fun herCase(): Part {
        val (start, element) = Part().addingElement("element 1")
        val (plate, p) = start.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"), element = element)
        val (cut, _) = plate.adding("cut", FaceMoveFeature(FaceReference("$p.top"), "-2 mm"), element = element)
        val (turned, _) = cut.adding(
            "turn",
            FaceRotation(FaceReference("$p.top"), RotationAxis.Principal(), "5 deg").alone(),
            element = element,
        )
        val (once, f1) = turned.adding(
            "Fillet",
            BlendFeature(emptyList(), "1 mm", faces = listOf(FaceReference("$p.side0"))),
            element = element,
        )
        val (twice, f2) = once.adding(
            "Fillet 2",
            BlendFeature(emptyList(), "1 mm", faces = listOf(FaceReference("$p.side1"))),
            element = element,
        )
        return twice.updating(f1) { it.copy(suppressed = true) }.updating(f2) { it.copy(suppressed = true) }
            .adding("Shell", ShellFeature("1 mm", open = listOf(FaceReference("$p.bottom"))), element = element).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
                element = element,
            ).first
    }

    /** Every face each feature reads, by feature: what grouping must keep. */
    private fun references(session: Session) = session.part.features.associate { it.id to it.definition.facesRead.toSet() }

    private fun shape(session: Session) = session.evaluation.solids.toSortedMap(compareBy { it.value }).map { (id, body) ->
        Triple(id, MassProperties.of(body).volume, body.bounds)
    }

    @Test
    fun groupingAnyRunOfRowsChangesNoGeometryAndFailsNothing() = groupsEveryRun(::part)

    @Test
    fun herCaseGroupedInsideAnElementKeepsEveryReference() = groupsEveryRun(::herCase)

    private fun groupsEveryRun(part: () -> Part) {
        val start = Session(Document.of(part()), "plate")
        assertEquals(emptyList(), start.evaluation.problems)
        val before = shape(start)
        // Every feature is a row of its own, the cut too (regression case 659).
        val rows = start.part.features.map { it.id }
        for (from in rows.indices) {
            for (to in from + 1..rows.size) {
                val run = rows.subList(from, to)
                val session = Session(Document.of(part()), "plate")
                session.view.select(rowsOf(run.map(Selection::Feature)))
                session.group()
                assertEquals(emptyList(), session.evaluation.problems, "grouping $run")
                assertEquals(references(start), references(session).filterKeys { it in references(start) }, "$run: references kept")
                assertEquals(before.size, shape(session).size)
                before.zip(shape(session)).forEach { (was, now) ->
                    assertEquals(was.first, now.first)
                    assertTrue(abs(was.second - now.second) <= 1e-6 * was.second, "$run: ${was.first} the same volume")
                    assertTrue(
                        (was.third.min - now.third.min).length <= 1e-6 && (was.third.max - now.third.max).length <= 1e-6,
                        "$run: where it stood",
                    )
                }
            }
        }
    }
}
