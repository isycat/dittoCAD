package dittocad.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.dissolving
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A group costs what its volumes dissolved cost, and nothing changed costs nothing. Counted, not timed: files read, bodies meshed and features computed.
 */
class GroupCostTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    // A stand: a base, and a block used twice, the second turned a quarter about z and moved 50 along x.
    private val text = StepExport.writeAssembly(
        "stand",
        listOf(
            StepPart("Base", listOf(StepSolid("base", base))),
            StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.Y, -Vec3.X))),
        ),
        "2026-11-12T00:00:00",
    )
    private val opened = StepDocuments.read(text, "stand.step").document
    private val element = opened.parts.single().elements.single().id

    /** What [edit] of [session]'s part costs: files read, bodies meshed and features computed. */
    private fun costOf(session: Session, edit: (Part) -> Part): Triple<Int, Int, Int> {
        val before = Triple(session.filesRead, session.bodiesMeshed, session.featuresComputed)
        session.change(edit(session.part))
        return Triple(session.filesRead - before.first, session.bodiesMeshed - before.second, session.featuresComputed - before.third)
    }

    @Test
    fun eachSolidIsReadAndMeshedOnceHoweverOftenItIsPlaced() {
        val session = Session(opened, "stand")
        assertEquals(2, session.filesRead, "the base, and the block once for both its places")
        assertEquals(2, session.bodiesMeshed, "the base, and the block once for both its places")
        assertEquals(3, session.scene.bodies.size)
    }

    @Test
    fun movingAGroupReadsAndMeshesNothingAgainAndCostsWhatItsVolumesDissolvedCost() {
        val group = Session(opened, "stand")
        val moved = costOf(group) { part -> part.copy(elements = part.elements.map { it.copy(origin = listOf("5 mm", "0 mm", "0 mm")) }) }
        assertEquals(0, moved.first, "no file read again")
        assertEquals(0, moved.second, "no body meshed again")
        val dissolved = Session(Document.of(opened.parts.single().dissolving(element)), "stand")
        val movedApart = costOf(dissolved) { part ->
            part.copy(
                features = part.features.map {
                    val imported = it.definition as ImportedFeature
                    it.copy(definition = imported.copy(origin = listOf("5 mm", "0 mm", "0 mm")))
                },
            )
        }
        assertEquals(movedApart, moved, "the group costs what its volumes cost, moved one by one")
        assertEquals(dissolved.scene.bodies.map { it.body.bounds }, group.scene.bodies.map { it.body.bounds })
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun drawingHoveringAndUndoingComputeAndMeshNothing() {
        val session = Session(opened, "stand")
        costOf(session) { part -> part.copy(elements = part.elements.map { it.copy(origin = listOf("5 mm", "0 mm", "0 mm")) }) }
        val before = Triple(session.filesRead, session.bodiesMeshed, session.featuresComputed)
        val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f)) { App(Workspace(session)) }
        try {
            var nanos = 0L
            repeat(FRAMES) {
                scene.sendPointerEvent(PointerEventType.Move, Offset(WIDTH / 2f + it * STEP, HEIGHT / 2f))
                nanos += FRAME_NANOS
                scene.render(nanos)
            }
        } finally {
            scene.close()
        }
        assertEquals(before, Triple(session.filesRead, session.bodiesMeshed, session.featuresComputed), "frames and hovering")
        session.undo()
        session.redo()
        assertEquals(before, Triple(session.filesRead, session.bodiesMeshed, session.featuresComputed), "undo and redo")
    }

    private companion object {
        const val WIDTH = 800
        const val HEIGHT = 600
        const val FRAMES = 12
        const val STEP = 9f
        const val FRAME_NANOS = 16_000_000L
    }
}
