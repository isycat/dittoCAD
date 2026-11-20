package dittocad.ui

import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Extruding one piece of a face a cut split acts on that piece alone (owner report 313), whether or not the piece was
 * extended or cut first: the sample plate's end face, split in two by the hole, each piece by itself.
 */
class SplitPieceExtrudeTest {
    private fun Session.pieces() = scene.faces.filter { it.body == "F1" && it.face.name.value.startsWith("F1.side1~") }

    @Test
    fun aPieceIsExtrudedAloneMovedFirstOrNot() {
        listOf(false, true).forEach { movedFirst ->
            fresh().pieces().indices.forEach { index ->
                val session = fresh()
                if (movedFirst) {
                    val piece = session.pieces()[index].face.name.value
                    session.add("extension", FaceMoveFeature(FaceReference(piece), "2 mm"))
                }
                val piece = session.pieces()[index]
                session.extrudeFrom(piece)
                session.typeDepth()
                assertEquals(emptyList(), session.evaluation.problems, "piece $index, moved first $movedFirst")
                val made = session.evaluation.bodies.filterKeys { it.creator == session.part.features.last().id }.values.single()
                val (low, high) = piece.face.bounds.min.y to piece.face.bounds.max.y
                assertTrue(
                    made.bounds.min.y >= low - 1e-6 && made.bounds.max.y <= high + 1e-6,
                    "piece $index, moved first $movedFirst: the extrusion stands on it alone, ${made.bounds} on $low..$high",
                )
            }
        }
    }

    private fun fresh() = Session(SampleModel.document(), SampleModel.TITLE)
}
