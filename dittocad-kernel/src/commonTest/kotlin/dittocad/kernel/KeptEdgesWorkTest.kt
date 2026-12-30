package dittocad.kernel

import dittocad.kernel.construct.KeptEdges
import dittocad.kernel.construct.KeptEdgesWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [KeptEdges] looks up candidate original edges only on the faces incident to a rejoined edge rather than indexing
 * every edge of the whole body, so checking a rejoined edge does constant work from 10 to 1,000 unrelated faces.
 */
class KeptEdgesWorkTest {
    private fun bodyWithUnrelatedBoxes(extraBoxes: Int): Body {
        val faces = ArrayList<Face>(6 * (extraBoxes + 1))
        faces += box(4.0, 4.0, 4.0, name = "target").faces
        for (i in 0 until extraBoxes) {
            val moved = box(2.0, 2.0, 2.0, Vec3((i + 2) * 10.0, 0.0, 0.0), name = "extra$i")
            faces += moved.faces
        }
        return Body(faces)
    }

    @Test
    fun keptEdgesChecksOnlyIncidentFacesFromTenToThousandUnrelatedFaces() {
        fun measured(extraBoxes: Int): Long {
            val whole = bodyWithUnrelatedBoxes(extraBoxes)
            // Warm whole's carried face-name and edge-face maps before measuring the rejoined edge check.
            val targetFace = whole.faces.first()
            val edge = targetFace.edges.first()
            val vertex = edge.startVertex
            whole.facesCalled(targetFace.name)
            whole.facesOn(edge)

            val localFaces = whole.facesAt.getValue(vertex)
            val localEdges = whole.edgesEnding(vertex)
            val facesOf = localEdges.associateWith { whole.facesOn(it) }
            val kept = KeptEdges(
                whole = whole,
                facesOf = facesOf,
                facesAt = mapOf(vertex to localFaces),
                edgesAt = mapOf(vertex to localEdges),
                made = KeptEdges.MadeAnew(stays = { true }, rejoined = setOf(edge), anew = emptySet()),
                tolerance = Tolerance.DEFAULT,
            )
            val before = KeptEdgesWork.edgesChecked
            assertTrue(kept.whereItWas(vertex), "original rejoined edge between the same faces must stay kept")
            val checked = KeptEdgesWork.edgesChecked - before

            // A rejoined edge whose faces differ from whole's is not kept.
            val movedBody = box(4.0, 4.0, 4.0, Vec3(0.0, 20.0, 0.0), name = "other")
            val foreignEdge = movedBody.faces.first().edges.first()
            val foreignVertex = foreignEdge.startVertex
            val foreignKept = KeptEdges(
                whole = whole,
                facesOf = movedBody.edgesEnding(foreignVertex).associateWith { movedBody.facesOn(it) },
                facesAt = mapOf(foreignVertex to movedBody.facesAt.getValue(foreignVertex)),
                edgesAt = mapOf(foreignVertex to movedBody.edgesEnding(foreignVertex)),
                made = KeptEdges.MadeAnew(stays = { true }, rejoined = setOf(foreignEdge), anew = emptySet()),
                tolerance = Tolerance.DEFAULT,
            )
            assertFalse(foreignKept.whereItWas(foreignVertex), "foreign rejoined edge must not be kept")
            return checked
        }

        val small = measured(SMALL_EXTRA_BOXES)
        val large = measured(LARGE_EXTRA_BOXES)
        assertTrue(small > 0L, "check must inspect at least one edge on the incident face")
        assertEquals(small, large, "edges checked must not grow with unrelated faces")
    }

    private companion object {
        const val SMALL_EXTRA_BOXES = 2
        const val LARGE_EXTRA_BOXES = 170
    }
}
