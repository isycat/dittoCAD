package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Report 34: every face a cut leaves drags, its floor and its walls, round or flat, each way. A plate with a round
 * pocket and a square pocket cut into its top, neither going through; each face the cuts made is picked alone in a
 * fresh session and dragged 1 mm out and 1 mm in by its arrow, and the plate changes with nothing said against it.
 */
class CutFacesDragTest {
    private fun session(): Session {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("80 mm", "60 mm"), "20 mm")).first
            .adding(
                "round pocket",
                ExtrudeFeature(
                    ProfileDefinition.Circle("8 mm"),
                    "10 mm",
                    origin = listOf("20 mm", "30 mm", "10 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
            .adding(
                "square pocket",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("16 mm", "12 mm"),
                    "10 mm",
                    origin = listOf("50 mm", "24 mm", "10 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        return Session(part, "pockets")
    }

    private fun Session.volume() = evaluation.bodies.values.sumOf { MassProperties.of(it).volume }

    @Test
    fun everyFaceACutLeavesDragsEachWay() {
        val cuts = session().part.features.filter { it.name.endsWith("pocket") }.map { it.id }.toSet()
        val count = session().scene.faces.size
        val failed = (0 until count).flatMap { index ->
            listOf(1.0, -1.0).mapNotNull { by ->
                val session = session()
                val face = session.scene.faces[index]
                if (makerOf(face) !in cuts) return@mapNotNull null
                val volume = session.volume()
                session.view.select(face)
                val name = "${face.face.name} by $by mm"
                when {
                    !session.dragPickedFace(by) -> "$name: no arrow to drag"
                    session.evaluation.problems.isNotEmpty() -> "$name: ${session.evaluation.problems.map { it.said }}"
                    abs(session.volume() - volume) < MOVED -> "$name: the plate did not change"
                    else -> null
                }
            }
        }
        val dragged = (0 until count).count { makerOf(session().scene.faces[it]) in cuts }
        assertTrue(dragged >= FACES_MADE, "the cuts made $dragged faces")
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    private companion object {
        /** The round pocket's floor and wall, the square pocket's floor and four walls. */
        const val FACES_MADE = 7

        /** The least change of volume a 1 mm drag of any of these faces makes, in mm³: the round wall's, 2π·8·10·1 is far more. */
        const val MOVED = 10.0
    }
}
