package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prisms beside the block chamfered, each of [SIDES] walls, as a large file's parts are of many faces each. */
private const val PRISMS = 15
private const val SIDES = 64

/**
 * The most finding a blend's marked faces may allocate for each face the scene shows, after a step of its edit: the
 * scene's index of makers keeps every mesh the step left alone, so what it makes is a body's, not a face's. Reading
 * every face's maker from its name, as each step did, took 49 bytes a face here; 6 since (2026-11-24).
 */
private const val BYTES_A_FACE = 10L

/** In a blend's edit context, each step of its edit finds the faces it marks without reading every face's maker. */
@Alone
class ContextFacesWorkTest {
    private val part = (1..PRISMS).fold(Part().adding("b0", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first) {
            made,
            index,
        ->
        val (sketched, sketch) = made.adding("s$index", SketchFeature(polygon(index * 30.0)))
        sketched.adding("p$index", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
    }

    /** A regular polygon of [SIDES] sides round a centre [x] along. */
    private fun polygon(x: Double): SketchDefinition {
        var drawn = SketchDefinition()
        val corners = (0 until SIDES).map { at ->
            val turn = 2 * PI * at / SIDES
            drawn.addingPoint(x + 10 * cos(turn), 10 * sin(turn)).also { drawn = it.first }.second
        }
        corners.indices.forEach { i ->
            drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
        }
        return drawn
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    @Test
    fun aStepOfABlendsEditFindsItsFacesWithoutReadingEveryFacesMaker() {
        val session = Session(part, "blocks")
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        session.blend(
            Blended(listOf(EdgeKey("F1", Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side0")).single(), faces))),
            BlendShape.CHAMFER,
        )
        val chamfer = session.part.features.last().id
        session.view.enter(null, chamfer)
        val size = { mm: Int -> session.update(chamfer) { it.copy(definition = (it.definition as BlendFeature).copy(size = "$mm mm")) } }
        size(1)
        session.contextFaces()
        // Warmed: the code compiled, as a drag's later steps find it.
        (2..20).forEach { mm ->
            size(mm % 3 + 1)
            session.contextFaces()
        }
        size(2)
        val shown = session.view.shown.faces.size
        val before = allocated()
        val marked = session.contextFaces()
        val each = (allocated() - before) / shown
        println("finding the marked faces allocates $each bytes for each of $shown faces")
        assertTrue(shown > PRISMS * SIDES, "only $shown faces shown")
        assertEquals(session.view.shown.faces.filter { makerOf(it) == chamfer }, marked, "the chamfer's own faces")
        assertTrue(marked.isNotEmpty(), "the chamfer marks its faces")
        assertTrue(each <= BYTES_A_FACE, "finding the marked faces allocates $each bytes a face shown, over $BYTES_A_FACE")
    }
}
