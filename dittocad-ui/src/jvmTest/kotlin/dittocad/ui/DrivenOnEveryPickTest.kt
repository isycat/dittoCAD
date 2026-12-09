package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A size a parameter drives says so, named and edited in place, on whatever measures it is picked: a face, an edge, or
 * two vertices, one matcher for all (`drivenAt`). The sample's plate is `thickness` thick.
 */
@OptIn(ExperimentalTestApi::class)
class DrivenOnEveryPickTest {
    @Test
    fun theThicknessReadsAsItsParameterOnAFaceAnEdgeAndTwoVertices() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val pickables = Pickables(sample.view.shown)
        val upright = pickables.edges.map { it.key }.first { key ->
            val line = key.edge.curve as? Line
            key.body == "F1" && line != null && abs(abs(line.direction.normalized() dot Vec3.Z) - 1.0) < 1e-9 &&
                abs(key.edge.startVertex.position.distanceTo(key.edge.endVertex.position) - 20.0) < 1e-9
        }
        val ends = listOf(upright.edge.startVertex.position, upright.edge.endVertex.position)
        val corners = pickables.vertices.keys.filter { it.vertex.position in ends && it.body == "F1" }.distinctBy { it.vertex.position }
        val side = sample.scene.faces.first { face: FaceKey -> face.body == "F1" && face.face.edges.any { it == upright.edge } }
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val shown = {
            waitForIdle()
            onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            }
        }
        mapOf(
            "the plate's side" to Selection.Faces(listOf(side)),
            "an upright edge" to Selection.Edges(listOf(upright)),
            "its two ends" to Selection.Vertices(corners),
        ).forEach { (what, picked) ->
            sample.view.select(picked)
            val texts = shown()
            assertTrue(texts.count { it == "thickness = 20" } == 1, "$what: the thickness named once: $texts")
            assertTrue(texts.none { it == "20" }, "$what: never as a bare 20 beside it: $texts")
        }
    }
}
