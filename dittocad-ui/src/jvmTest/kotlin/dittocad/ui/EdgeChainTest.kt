package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A double click on an edge selects its chain of linked edges (owner, 2026-11-16): on through each corner while the
 * next edge stays within 30° of the reference plane, a face selected before where it bounds the edge, else the face
 * the view sees more squarely; a box's face is one chain, which its other edges leave.
 */
@OptIn(ExperimentalTestApi::class)
class EdgeChainTest {
    private fun box() = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first

    /** The box's face that faces along [normal]. */
    private fun Session.boxFace(normal: Vec3): FaceKey = scene.faces.first { key ->
        val face = key.face
        val surface = face.surface
        surface is Plane && abs(surface.frame.z dot normal) > 1 - 1e-9 && face.loops.size == 1 &&
            face.edges.size == 4 && face.edges.all { it.curve is Line }
    }

    @Test
    fun aChainRunsAroundTheReferenceFaceAndStopsWhereEdgesLeaveIt() {
        val sample = Session(box(), "box")
        val pickables = Pickables(sample.view.shown)
        listOf(Vec3.Z, Vec3.X, Vec3.Y).forEach { normal ->
            val face = sample.boxFace(normal)
            val start = pickables.edges.first { it.key.edge === face.face.edges.first() }
            val chain = edgeChain(start, pickables.edges, face, facing = Vec3.Z)
            assertEquals(face.face.edges.toSet(), chain.map { it.edge }.toSet(), "the face selected before, normal $normal")
        }
        val top = sample.boxFace(Vec3.Z)
        val start = pickables.edges.first { it.key.edge === top.face.edges.first() }
        val seen = edgeChain(start, pickables.edges, null, facing = Vec3(0.2, 0.1, 1.0).normalized())
        assertEquals(top.face.edges.toSet(), seen.map { it.edge }.toSet(), "nothing selected, the face seen squarely")
    }

    @Test
    fun aDoubleClickOnAnEdgeInTheWindowSelectsItsChain() {
        val workspace = Workspace(Session(box(), "box"))
        val sample = checkNotNull(workspace.front)
        val top = sample.boxFace(Vec3.Z)
        var selected: Selection? = null
        uiTest {
            setContent { App(workspace) }
            waitForIdle()
            val view = onNodeWithContentDescription("model view")
            val size = view.fetchSemanticsNode().size
            val edge = top.face.edges.minBy { it.midpoint.distanceTo(sample.view.camera.eye) }
            val pixel = checkNotNull(sample.view.camera.project(edge.midpoint, size.width, size.height)).pixel
            view.performMouseInput { doubleClick(Offset(pixel.x.toFloat(), pixel.y.toFloat())) }
            waitForIdle()
            selected = sample.view.selection
        }
        val edges = (selected as? Selection.Edges)?.edges?.map { it.edge }?.toSet()
        assertTrue(edges != null && edges.size >= 2, "a chain of edges is selected: $selected")
    }
}
