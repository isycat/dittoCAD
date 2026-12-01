package dittocad.ui

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The undo history a recovery and a failure report keep, written as text: the file a solid was read from is written once,
 * however many steps hold it, and read back into every one. Each step wrote the whole file, and a failure report of the
 * RC buggy, written on the window's thread, ran it out of memory (2026-11-19). Counted, never timed.
 */
class RecoveryHistoryTextTest {
    private val step = StepExport.write(
        "box",
        listOf(StepSolid("box", Solids.box(Vec3(10.0, 4.0, 2.0), "box", Frame.WORLD).orThrow())),
        "2026-11-19T00:00:00",
    )

    @Test
    fun aFileReadIsWrittenOnceHoweverManyStepsHoldItAndReadBackIntoEach() {
        val (imported, _) = Part().adding("box", ImportedFeature("box.step", PackedText.of(step)))
        val session = Session(imported.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first, "box")
        repeat(EDITS) { i ->
            val block = session.part.features.last()
            session.update(block.id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${21 + i} mm")) }
        }
        session.undo()
        val kept = session.history
        assertEquals(EDITS - 1, kept.first.size)
        val text = session.recoveryState()
        assertEquals(1, text.split(marker()).size - 1, "the file written once in a history of ${kept.first.size + kept.second.size} steps")
        val again = Session(session.document, "box")
        again.restoreRecovery(text)
        assertEquals(kept.first.map { it.first }, again.history.first.map { it.first }, "every step to undo read back whole")
        assertEquals(kept.second.map { it.first }, again.history.second.map { it.first }, "and every step to redo")
    }

    // A stretch of the file's text no other part of the history has, as JSON writes it.
    private fun marker() = step.lines().first { "ADVANCED_BREP_SHAPE_REPRESENTATION" in it }

    private companion object {
        const val EDITS = 6
    }
}
