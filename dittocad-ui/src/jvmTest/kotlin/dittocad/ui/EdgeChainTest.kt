package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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

    /**
     * Wabeco's round table, "23 - Plateau rond" (2026-11-18): a double click on its rim turned off the
     * plane instead of following the circle. A disc whose rim a file writes as
     * arcs, its wall in as many faces with an edge down the wall between each two: the wall is read as one face and
     * each rim as one whole circle, and a double click on the top rim selects the whole rim, from whatever
     * side it is seen and whichever of its faces was selected before, and never an edge down the wall.
     */
    @Test
    fun aRimInArcsIsTheWholeCircleAndNeverTheEdgesDownTheWall() {
        val corners = listOf(0.0, 150.0, 260.0).map { degrees ->
            val turn = Math.toRadians(degrees)
            Vec2(PLATE * cos(turn), PLATE * sin(turn))
        }
        val rim = ProfileLoop.Path(corners[0], (corners.drop(1) + corners[0]).map { Segment.ArcTo(it, Vec2(0.0, 0.0), true) })
        val plate = Solids.extrude(Profile(rim), Frame.WORLD, THICK, "plateau").orThrow()
        val sample = Session(
            StepDocuments.read(StepExport.write("plateau", listOf(StepSolid("plateau", plate)), "2026-11-18T00:00:00"), "plateau.step")
                .document,
            "plateau",
        )
        val pickables = Pickables(sample.view.shown)
        val top = pickables.edges.filter { drawn -> drawn.key.edge.curve is Circle && drawn.key.edge.midpoint.z > THICK / 2 }
        assertEquals(1, top.size, "the rim written in three arcs is read as one circle")
        assertTrue(pickables.edges.none { it.key.edge.curve is Line }, "no edge runs down the wall")
        val sides = listOf(Vec3.X, Vec3(-0.3, 1.0, 0.2).normalized(), Vec3(0.2, 0.1, 1.0).normalized())
        top.forEach { start ->
            val references = listOf(null) + start.faces
            sides.forEach { facing ->
                references.forEach { reference ->
                    val chain = edgeChain(start, pickables.edges, reference, facing)
                    assertEquals(
                        top.map {
                            it.key
                        }.toSet(),
                        chain.toSet(),
                        "from ${start.key.edge.midpoint}, seen along $facing, $reference",
                    )
                }
            }
        }
    }

    private companion object {
        const val PLATE = 40.0
        const val THICK = 12.0
    }
}
