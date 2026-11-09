package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cylinders added to the app's sample part, as the window makes them: made as a new body, then switched to an add, each
 * result evaluated and meshed at the window's chord tolerance; and an add that meets nothing, a volume of its own.
 */
class AddTest {
    /** A 70 x 40 x 20 plate, a 40 mm block beside it, and a hole of radius 8 mm at (70, 20) through both. */
    private val sample = Part()
        .withParameter("thickness", "20 mm")
        .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding(
            "block",
            FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm", origin = listOf("70 mm", "0 mm", "0 mm")),
        ).first
        .adding(
            "through hole",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("8 mm"),
                "-40 mm",
                origin = listOf("70 mm", "20 mm", "30 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    private fun added(radius: Double, centre: Pair<Double, Double>, bottom: Double, top: Double): Evaluation {
        val (document, cylinder) = sample.adding(
            "cylinder",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("$radius mm"),
                "${top - bottom} mm",
                origin = listOf("${centre.first} mm", "${centre.second} mm", "$bottom mm"),
            ),
        )
        val evaluator = Evaluator()
        evaluator.evaluate(document)
        return evaluator.evaluate(
            document.updating(cylinder) {
                it.copy(definition = (it.definition as FeatureDefinition.Extrude).copy(operation = Operation.Add()))
            },
        )
    }

    private fun meshVolume(mesh: BodyMesh): Double = mesh.faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
            (a dot (b cross c)) / 6
        }
    }

    /** Every body meshes, and each mesh encloses the body's volume to within what its chord tolerance allows. */
    private fun assertMeshes(evaluation: Evaluation, what: String) {
        evaluation.bodies.forEach { (id, body) ->
            val mesh = Tessellator(CHORD).mesh(body)
            assertTrue(mesh is Outcome.Done, "$what: $id does not mesh: $mesh")
            val exact = MassProperties.of(body).volume
            val meshed = meshVolume(mesh.value)
            assertTrue(abs(meshed - exact) / exact < MESH_VOLUME_ERROR, "$what: $id's mesh encloses $meshed, not $exact")
        }
    }

    @Test
    fun anAddThatMeetsNothingIsAVolumeOfItsOwn() {
        val stray = FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("10 mm", "10 mm"),
            "10 mm",
            origin = listOf("0 mm", "0 mm", "60 mm"),
            operation = Operation.Add(),
        )
        val (document, boss) = sample.adding("stray boss", stray)
        val evaluation = Evaluator().evaluate(document)
        assertEquals(emptyList(), evaluation.problems, "an add needs nothing to add to")
        val made = evaluation.bodies.getValue(BodyId(boss.value))
        assertEquals(1000.0, MassProperties.of(made).volume, 1e-9, "its own volume, as a new body's")
        assertEquals(60.0, made.bounds.min.z, 1e-9)
        assertEquals(3, evaluation.bodies.size, "the plate and the block as before, and the add's own")
    }

    @Test
    fun aCylinderOnThePlatesCornerAndTallerThanItAddsAndMeshes() {
        val evaluation = added(10.0, 0.0 to 0.0, 0.0, 30.0)
        assertEquals(emptyList(), evaluation.problems)
        val plate = evaluation.bodies.getValue(BodyId("F1"))
        // The plate less the half of the hole inside it, and the cylinder less the quarter of it inside the plate.
        val expected = 70.0 * 40.0 * 20.0 - PI * 8.0 * 8.0 / 2 * 20.0 + PI * 10.0 * 10.0 * 30.0 - PI * 10.0 * 10.0 / 4 * 20.0
        val volume = MassProperties.of(plate).volume
        assertTrue(abs(volume - expected) < 1e-6 * expected, "$volume against $expected")
        assertMeshes(evaluation, "on the corner")
    }

    @Test
    fun cylindersJoinedOnTheSampleAtDegeneratePlacesJoinAndMesh() {
        val placements = listOf(
            "on the corner" to Triple(10.0, 0.0, 0.0),
            "over the edge" to Triple(8.0, 0.0, 20.0),
            "on the far corner" to Triple(5.0, 70.0, 40.0),
            "on the hole" to Triple(8.0, 70.0, 20.0),
            "tangent to the front" to Triple(5.0, 20.0, 5.0),
            "through the corner" to Triple(5.0, 3.0, 4.0),
        )
        val spans = listOf(0.0 to 10.0, 0.0 to 20.0, 0.0 to 30.0, -10.0 to 30.0)
        placements.forEach { (name, placement) ->
            val (radius, x, y) = placement
            spans.forEach { (bottom, top) ->
                val what = "$name from $bottom to $top"
                val evaluation = added(radius, x to y, bottom, top)
                assertEquals(emptyList(), evaluation.problems, what)
                assertMeshes(evaluation, what)
            }
        }
    }

    private companion object {
        const val CHORD = 0.02
        const val MESH_VOLUME_ERROR = 2e-3
    }
}
