package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.pressingOrPulling
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face pressed or pulled after a shell or a blend was made, added as the app's face drag adds it
 * ([pressingOrPulling]). A face move places the face, and what reads the face follows it (owner reports 311, 314,
 * 315): a chamfer on its edge keeps its size, and a shell's walls keep their thickness round it, whichever was made
 * first and whether or not the rows had been dragged into an order, which gives each its place as its priority. A
 * face of the hollow is the shell's own, so a move of it follows the shell and changes that wall alone.
 * A 40 × 30 × 20 block, its walls 2 mm, its 40 mm side pulled out 5 mm.
 */
class FaceMoveOrderTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val openShell = ShellFeature("2 mm", open = listOf(FaceReference("F1.top")))
    private val closedShell = ShellFeature("2 mm", bodies = listOf(BodyId("F1")))
    private val bottomEdge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.bottom"))
    private val chamfer = BlendFeature(listOf(bottomEdge), "2 mm", BlendShape.CHAMFER)
    private val fillet = BlendFeature(listOf(EdgeReference(FaceReference("F1.side1"), FaceReference("F1.side2"))), "1 mm")

    private fun ranked(part: Part) = part.copy(features = part.features.mapIndexed { index, feature -> feature.copy(priority = index) })

    /** [part] as it is and with its rows dragged into an order, each then with [face] moved by [distance]. */
    private fun moved(part: Part, face: String, distance: String = "5 mm") =
        listOf(part, ranked(part)).map { it.pressingOrPulling(FaceName(face), distance).first }

    /** The volume of [part]'s block, sound and without a problem, and the names of its features in the order they applied. */
    private fun volume(part: Part): Pair<Double, List<String>> {
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        val body = evaluation.bodies.getValue(BodyId("F1"))
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume to evaluation.order.map { id -> part.features.single { it.id == id }.name }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, got $actual")

    @Test
    fun aShellsWallsKeepTheirThicknessRoundAFacePulledOutAfterIt() {
        val shelled = Part().adding("block", block).first.adding("shell", openShell).first
        moved(shelled, "F1.side0").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals(listOf("block", "extension", "shell"), order)
            assertNear(40.0 * 35.0 * 20.0 - 36.0 * 31.0 * 18.0, volume, "open at the top")
        }
        moved(Part().adding("block", block).first.adding("shell", closedShell).first, "F1.side0").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals(listOf("block", "extension", "shell"), order)
            assertNear(40.0 * 35.0 * 20.0 - 36.0 * 31.0 * 16.0, volume, "closed all round")
        }
        // With a fillet made after the shell, on the shelled block's upright edge: the move still comes before the
        // shell, the fillet after it, where the rows' places once put the move after the shell and thickened its wall.
        moved(shelled.adding("fillet", fillet).first, "F1.side0").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals(listOf("block", "extension", "shell", "fillet"), order)
            assertNear(40.0 * 35.0 * 20.0 - 36.0 * 31.0 * 18.0 - 20.0 * (1 - PI / 4), volume, "a fillet after the shell")
        }
    }

    @Test
    fun aChamferKeepsItsSizeOnTheEdgeOfAFacePulledOutAfterIt() {
        val chamfered = Part().adding("block", block).first.adding("chamfer", chamfer).first
        moved(chamfered, "F1.side0").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals(listOf("block", "extension", "chamfer"), order)
            assertNear(40.0 * 35.0 * 20.0 - 40.0 * 2.0, volume, "its side pulled out")
        }
        moved(chamfered.adding("fillet", fillet).first, "F1.bottom").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals("extension", order[1], "$order")
            assertNear(40.0 * 30.0 * 25.0 - 40.0 * 2.0 - 25.0 * (1 - PI / 4), volume, "its bottom pulled out, a fillet up its side")
        }
    }

    @Test
    fun aFaceTurnedAboutItsOwnEdgeAfterAFilletRoundItAndAnotherApartIsNoLoop() {
        // Report 81: the bottom's fillet must follow the bottom's move, the rim's fillet, made after it, waits for that
        // fillet, so the move, made last and turned about the bottom's own edge, may not wait for the rim's fillet.
        val rim = BlendFeature(listOf(EdgeReference(FaceReference("F1.side1"), FaceReference("F1.top"))), "1 mm")
        val filleted = Part().adding("block", block).first.adding("round", BlendFeature(listOf(bottomEdge), "2 mm")).first
            .adding("rim", rim).first
        listOf(RotationAxis.OwnAxis(FaceReference("F1.bottom"), 0), RotationAxis.Edge(bottomEdge)).forEach { about ->
            val turned = FaceMoveFeature(
                FaceReference("F1.bottom"),
                "0 mm",
                rotations = listOf(FaceRotation(FaceReference("F1.bottom"), about, "-5 deg")),
            )
            val evaluation = Evaluator().evaluate(filleted.adding("extension", turned).first)
            assertEquals(emptyList(), evaluation.problems, "turned about $about")
            assertEquals(listOf("F1", "F4", "F2", "F3"), evaluation.order.map { it.value }, "the move before the fillet round it")
        }
    }

    @Test
    fun aFaceOfTheHollowMovesAfterTheShellThatMadeIt() {
        val shelled = Part().adding("block", block).first.adding("shell", openShell).first
        moved(shelled, "F2.F1.side0", "-1 mm").forEach { part ->
            val (volume, order) = volume(part)
            assertEquals(listOf("block", "shell", "cut"), order)
            assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0 - 36.0 * 18.0 * 1.0, volume, "that wall 1 mm thinner")
        }
    }
}
