package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.outlineOf
import dittocad.model.evaluation.using
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Report 352: a solid imported from a STEP file is a volume like any other, and the outline of its faces is used the same way. */
class UsedStepEdgesTest {
    // A 40 × 30 × 5 plate with a hole of radius 5 through its middle, written to STEP and read back.
    private val plate = Solids.extrude(
        Profile(Profile.rectangle(40.0, 30.0).outer, listOf(ProfileLoop.Round(Vec2(20.0, 15.0), 5.0, true))),
        Frame.WORLD,
        5.0,
        "plate",
    ).orThrow()
    private val text = StepExport.writeAssembly(
        "plate",
        listOf(StepPart("Plate", listOf(StepSolid("plate", plate)))),
        "2026-11-12T00:00:00",
    )

    @Test
    fun anImportedPlatesTopIsUsedAsFourLinesAndACircleThatExtrude() {
        val part = StepDocuments.read(text, "plate.step").document.parts.single()
        val imported = part.features.single()
        val evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }
        val body = BodyId.of(imported.id)
        val top = evaluation.solids.getValue(body).faces.single { face ->
            (face.surface as? Plane)?.let { abs(it.frame.origin.z - 5.0) < 1e-9 } == true
        }
        val (sketched, sketch) = part.adding("sketch", SketchFeature(SketchDefinition(faceLink = linkTo(body, top.name))))
        val placed = Evaluator().evaluate(sketched).also { assertEquals(emptyList(), it.problems) }
        val frame = assertNotNull(placed.sketches[sketch]).frame
        assertTrue(frame.z.distanceTo(Vec3.Z) < 1e-12, "the sketch faces out of the plate's top")
        val using = SketchDefinition(faceLink = linkTo(body, top.name)).using(outlineOf(linkTo(body, top.name), placed.solids), frame)
        assertEquals(0, using.unusable)
        assertEquals(4, using.sketch.curves.count { it is SketchCurve.Line })
        assertEquals(1, using.sketch.curves.count { it is SketchCurve.Circle })
        val (raised, extrusion) = sketched.updating(sketch) { it.copy(definition = SketchFeature(using.sketch)) }
            .adding("raised", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"))
        val made = Evaluator().evaluate(raised).also { assertEquals(emptyList(), it.problems) }
        val volume = MassProperties.of(made.solids.getValue(BodyId.of(extrusion))).volume
        // The plate's top extrudes with its hole, as the face itself would.
        assertTrue(abs(volume - (40.0 * 30.0 - PI * 25.0) * 5.0) < 1e-6, "volume $volume")
    }
}
