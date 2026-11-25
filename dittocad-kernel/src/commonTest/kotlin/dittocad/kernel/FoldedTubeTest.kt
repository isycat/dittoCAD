package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A block's top front edge rounded at 2, then the end's top edge rounded at 1 on round the first round's end: where the
 * second runs out along the end's edge with the front, its ball rolls round the round's end, a curve of radius 1 as
 * large as the ball, and the tube it sweeps comes to a point round from the face, on the curve's centre. That point has
 * no normal and bounds no bend; the tube's bend near the face is bounded all the same, as tracing a curve over it asks.
 */
class FoldedTubeTest {
    private val block = box(20.0, 10.0, 10.0, name = "block")

    private fun between(body: Body, a: (Face) -> Boolean, b: (Face) -> Boolean): Edge = body.edges.single { edge ->
        val faces = body.faces.filter { edge in it.edges }
        faces.any(a) && faces.any(b)
    }

    private val top = { face: Face -> face.surface !is Cylinder && abs(face.bounds.min.z - 10.0) < 1e-9 }
    private val front = { face: Face -> face.surface !is Cylinder && abs(face.bounds.max.y) < 1e-9 }
    private val end = { face: Face -> face.surface !is Cylinder && abs(face.bounds.max.x) < 1e-9 }

    @Test
    fun aTubeThatComesToAPointRoundFromItsFaceHasItsBendBoundedByTheFace() {
        val rounded = Blends.fillet(block, listOf(between(block, top, front)), 2.0, "first").orThrow()
        val first = { face: Face -> face.name.value.startsWith("first") }
        val both = Blends.fillet(rounded, listOf(between(rounded, end, top), between(rounded, end, first)), 1.0, "second").orThrow()
        val tubes = both.faces.filter { it.surface is Pipe }
        assertTrue(tubes.isNotEmpty(), "the second's ball rolls out along a tube: ${both.faces.map { it.name.value }}")
        tubes.forEach { face ->
            val bend = (face.surface as Pipe).easedCurvature(face.edges.first().midpoint, 0.5)
            assertTrue(bend.isFinite() && bend >= 1.0 - 1e-9, "${face.name.value}: bent at least as its ball, $bend")
        }
    }
}
