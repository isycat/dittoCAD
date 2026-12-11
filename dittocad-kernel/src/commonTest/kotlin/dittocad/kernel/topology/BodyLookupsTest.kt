package dittocad.kernel.topology

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The body's own maps answer every lookup as walking the whole body would, in the body's order. */
class BodyLookupsTest {
    private val body: Body = (0 until BOXES).flatMap { index ->
        val at = Frame(Vec3(index * 2.0, (index % ROW) * 2.0, 0.0), Vec3.X, Vec3.Y)
        Solids.box(Vec3(1.0, 1.0, 1.0), "b$index", at).orThrow().faces
    }.let { faces ->
        // Two faces under one name, and a face answering to another's name, as merged and split faces do.
        val twin = faces[1].let { Face(it.surface, it.forward, it.loops, faces[0].name, it.origins) }
        val merged = faces[2].let { Face(it.surface, it.forward, it.loops, it.name, it.origins + faces[3].name) }
        Body(listOf(faces[0], twin, merged) + faces.drop(3), null)
    }

    @Test
    fun facesByNameAreTheFacesAWalkFinds() {
        body.faces.flatMap { it.origins + it.name }.distinct().forEach { name ->
            assertEquals(body.faces.filter { it.name == name }, body.facesCalled(name))
            assertSame(body.faces.firstOrNull { it.name == name }, body.faceCalled(name))
            assertEquals(body.faces.filter { it.name == name || name in it.origins }, body.facesAnswering(name))
            assertSame(body.faces.firstOrNull { it.name == name || name in it.origins }, body.faceNamed(name))
        }
        assertEquals(null, body.faceNamed(FaceName("none")))
    }

    @Test
    fun facesByAGroupOfNamesAreTheFacesAWalkFinds() {
        val names = body.faces.flatMap { it.origins + it.name }.distinct()
        listOf(emptyList(), names.take(1), names.take(3).reversed(), names.filterIndexed { i, _ -> i % ROW == 0 }, names).forEach { group ->
            val asked = group + group.take(1)
            assertEquals(body.faces.filter { it.name in asked }, body.facesCalledAny(asked))
            assertEquals(body.faces.filter { face -> face.origins.any { it in asked } }, body.facesAnsweringAny(asked))
        }
    }

    @Test
    fun facesOnAnEdgeAndEdgesAtAVertexAreThoseAWalkFinds() {
        body.edges.forEach { edge -> assertEquals(body.faces.filter { edge in it.edges }, body.facesOn(edge)) }
        body.vertices.forEach { vertex ->
            assertEquals(body.edges.filter { it.startVertex === vertex || it.endVertex === vertex }, body.edgesEnding(vertex))
        }
    }

    private companion object {
        const val BOXES = 40
        const val ROW = 7
    }
}
