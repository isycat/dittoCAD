package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.ImportedFeature
import dittocad.model.document.PartId
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parts that each place a file's solid in them, turned and overlapping, as a STEP assembly's parts place theirs, are
 * boxed, drawn and their pairs ordered for the collision search through the one solid and each placement: no surface
 * or curve of a placed solid is moved and no net copied (the front suspension's open moved 20,531 and copied 4,501).
 * The search's own intersections, which place what they intersect, come after.
 */
class OpenedAssemblyMovesNothingTest {
    private val step = StepExport.write(
        "block",
        listOf(StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow())),
        "",
    )

    private val document = run {
        val read = StepDocuments.read(step, "block.step", asDocument = false).document
        val part = read.parts.single()
        read.copy(
            parts = (0 until PARTS).map { i ->
                val by =
                    Transform.translation(Vec3(2.0 * i, 1.0, -0.5)) after
                        Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.3 * (i + 1))
                part.copy(
                    id = PartId("P${i + 1}"),
                    name = "block ${i + 1}",
                    features = part.features.map { feature ->
                        (feature.definition as? ImportedFeature)?.let { feature.copy(definition = it.copy(placing = by.numbers())) }
                            ?: feature
                    },
                )
            },
        )
    }

    @Test
    fun openingAndDrawingMovesNoSurfaceOfAPlacedSolid() {
        val before = MovedCopies.moved to MovedCopies.nets
        val session = Session(document, "placed").also { it.view.enterPart(null) }
        assertEquals(PARTS, session.view.drawing.scene.bodies.count { !colliding(it.id) }, "every part drawn")
        assertTrue(
            session.view.drawing.scene.bodies.all {
                it.body.motion?.transform != Transform.IDENTITY
            },
            "each solid placed in its part",
        )
        assertTrue(session.collisionSearch?.begun == true || session.colliding != null, "the collision search's pairs ordered")
        assertEquals(before, MovedCopies.moved to MovedCopies.nets, "surfaces and curves moved, nets copied")
    }

    private companion object {
        const val PARTS = 3
    }
}
