package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A solid read from a file and standing where the file put it is the solid read: its faces named under the feature,
 * their surfaces the ones read, none copied by a move of nothing.
 */
class ImportedSolidSharedTest {
    private val file = PackedText.of(
        StepExport.write("block", listOf(StepSolid("block", Solids.box(Vec3(34.0, 20.0, 10.0), "block", Frame.WORLD).orThrow())), ""),
    )

    @Test
    fun aSolidStandingWhereItsFilePutItCopiesNoSurface() {
        val part = Part().adding("Block", ImportedFeature("block.step", file, Transform.IDENTITY.numbers())).first
        val evaluator = Evaluator()
        val made = evaluator.evaluate(part).bodies.values.single()
        val read = checkNotNull(evaluator.keptSolidsOf(part, file)).single().body
        assertEquals(read.faces.size, made.faces.size)
        val copied = made.faces.zip(read.faces).count { (face, wasRead) -> face.surface !== wasRead.surface }
        assertEquals(0, copied, "surfaces copied of ${read.faces.size}")
    }
}
