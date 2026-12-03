package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Moving one solid of an opened file of many, all held in the one element the file opens as, costs that solid and what
 * depends on it: no file read, no body meshed, every other volume's mesh kept (the Wabeco file: moving one of its 58
 * solids took 8.9 s). Counted, not timed.
 */
class MoveOneSolidCostTest {
    private val solids = 12

    private val opened = StepDocuments.read(
        StepDocuments.write(
            Document.of(
                (0 until solids).fold(Part(name = "Rack")) { part, index ->
                    part.adding(
                        "Block $index",
                        ExtrudeFeature(
                            ProfileDefinition.Rectangle("8 mm", "8 mm"),
                            "8 mm",
                            origin = listOf("${index * 20} mm", "0 mm", "0 mm"),
                        ),
                    ).first
                },
            ),
            "Rack",
            Evaluator(),
            "2026-11-12T00:00:00Z",
            embed = false,
        ),
        "Rack.step",
    ).document

    /** [part] with its [index]th solid moved to [x] along x from where the file puts it. */
    private fun moved(part: Part, index: Int, x: String): Part = part.updating(part.features[index].id) { feature ->
        feature.copy(definition = (feature.definition as ImportedFeature).copy(origin = listOf(x, "0 mm", "0 mm")))
    }

    /** What [edit] of [session]'s part costs: files read, bodies meshed and features computed. */
    private fun costOf(session: Session, edit: (Part) -> Part): Triple<Int, Int, Int> {
        val before = Triple(session.filesRead, session.bodiesMeshed, session.featuresComputed)
        session.change(edit(session.part))
        return Triple(session.filesRead - before.first, session.bodiesMeshed - before.second, session.featuresComputed - before.third)
    }

    @Test
    fun movingOneSolidReadsAndMeshesNothingAndComputesOnlyIt() {
        val session = Session(opened, "Rack")
        assertTrue(session.part.elements.size == 1 && session.part.features.all { it.element != null }, "one element holds them all")
        assertEquals(solids, session.scene.bodies.size)
        val meshes = session.scene.bodies.associate { it.id to it.mesh }
        val owns = session.scene.bodies.associate { it.id to it.own }
        assertEquals(Triple(0, 0, 1), costOf(session) { moved(it, 3, "5 mm") }, "no file read, no body meshed, one solid computed")
        assertEquals(Triple(0, 0, 1), costOf(session) { moved(it, 3, "9 mm") }, "and again")
        assertEquals(solids, session.scene.bodies.count { meshes[it.id] === it.mesh }, "every volume keeps its mesh, the moved one too")
        val shifted = session.scene.bodies.single { owns[it.id] != it.own }
        assertTrue(shifted.mesh.faces.all { it.face in shifted.body.faces }, "the moved one drawn from its own faces, by its motion")
    }

    @Test
    fun aCutAcrossTheMovedSolidIsAllElseComputed() {
        val cut =
            ExtrudeFeature(
                ProfileDefinition.Circle("2 mm"),
                "20 mm",
                origin = listOf("64 mm", "4 mm", "-5 mm"),
                operation = Operation.Cut(),
            )
        val session = Session(opened.updatingPart(opened.parts.single().id) { it.adding("Hole", cut).first }, "Rack")
        assertEquals(emptyList(), session.evaluation.problems)
        val (read, meshed, computed) = costOf(session) { moved(it, 3, "2 mm") }
        assertEquals(0, read, "no file read")
        assertEquals(2, computed, "the moved solid and the cut across it")
        assertEquals(1, meshed, "only the cut solid, changed in shape, is meshed")
    }
}
