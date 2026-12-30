package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Turning the view does only the work of the view itself (PERF-82), counted and never timed: with nothing picked, no
 * chrome, panel, inspector, action bar or overlay composes, [SizesAndHandles] never reads the camera, the move gizmo
 * never runs, and the same work runs among 10 and 1,000 unrelated bodies; with a face picked, its dimension layouts
 * are shaped once rather than each frame and the move gizmo stays idle.
 */
@OptIn(ExperimentalTestApi::class)
class OrbitFrameWorkTest {
    private data class OrbitCounts(
        val framesDrawn: Int,
        val turnedDraws: Long,
        val followingChecks: Long,
        val movingChecks: Long,
        val evaluations: Int,
        val meshed: Int,
        val highlightSets: Int,
        val composed: Map<String, Int>,
    )

    @Test
    fun turningTheViewWithNothingPickedDoesNoOverlayOrChromeWork() = uiTest {
        PanelWork.by.clear()
        val session = Session(documentOf(FEW), "parts")
        var framesDrawn = 0
        val workspace = Workspace(session, modelDrawing = { _, _, _ -> framesDrawn++ })
        setContent { DittoScreen(workspace) }
        settle()
        // Sketch overlays are guarded when no sketch is open, so they never compose even initially.
        assertEquals(null, PanelWork.by["SketchOverlay"], "SketchOverlay composed with no sketch open: ${PanelWork.by}")
        assertEquals(0L, session.view.followingChecks, "SizesAndHandles read the camera with nothing selected")
        assertEquals(0L, session.view.movingChecks, "moving gizmo ran with nothing selected")

        val camera = session.view.camera
        val drawnBefore = framesDrawn
        val turnedBefore = session.view.turnedDraws
        PanelWork.by.clear()
        repeat(STEPS) { step ->
            session.view.camera = camera.orbited(ORBIT * (step + 1), 0.0)
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(STEPS, framesDrawn - drawnBefore, "each orbit step reached the model drawing")
        assertEquals(STEPS.toLong(), session.view.turnedDraws - turnedBefore, "each orbit step drew a turned view")
        assertEquals(emptyMap(), PanelWork.by.toMap(), "chrome, panels or overlays composed during bare orbit")
        assertEquals(0L, session.view.followingChecks, "SizesAndHandles evaluated during bare orbit")
        assertEquals(0L, session.view.movingChecks, "move gizmo evaluated during bare orbit")
    }

    @Test
    fun turningTheViewDoesTheSameWorkAmongTenAndAThousandBodies() {
        val few = measureBareOrbit(FEW)
        val many = measureBareOrbit(MANY)
        assertEquals(few, many, "orbit work grew between $FEW and $MANY bodies")
        assertEquals(STEPS, few.framesDrawn, "every orbit frame was drawn")
        assertEquals(0L, few.followingChecks, "no SizesAndHandles evaluations during bare orbit")
        assertEquals(0L, few.movingChecks, "no move gizmo evaluations during bare orbit")
        assertEquals(emptyMap(), few.composed, "no chrome or panel recompositions during bare orbit")
    }

    @Test
    fun turningTheViewWithAFacePickedReusesDimensionLayoutsAndSkipsMoveGizmo() {
        fun run(count: Int): Pair<OrbitCounts, Long> {
            var counts: OrbitCounts? = null
            var shapedDelta = -1L
            uiTest {
                val session = Session(documentOf(count), "parts")
                session.view.enterPart(session.document.parts.first().id)
                session.view.camera = VIEW
                val topFace = session.scene.faces.first { it.face.name.value.endsWith("top") }
                session.view.select(topFace)
                var framesDrawn = 0
                val workspace = Workspace(session, modelDrawing = { _, _, _ -> framesDrawn++ })
                setContent { DittoScreen(workspace) }
                settle()
                // One orbit step warms the face's dimension layouts; subsequent orbit frames reuse them.
                val camera = session.view.camera
                session.view.camera = camera.orbited(ORBIT, 0.0)
                mainClock.advanceTimeByFrame()
                waitForIdle()

                val drawnBefore = framesDrawn
                val turnedBefore = session.view.turnedDraws
                val followingBefore = session.view.followingChecks
                val movingBefore = session.view.movingChecks
                val evalBefore = session.partsEvaluated
                val meshBefore = session.bodiesMeshed
                val setsBefore = session.view.highlighted.setsMade
                val shapedBefore = dimensionLayoutsMeasured
                PanelWork.by.clear()
                repeat(STEPS) { step ->
                    session.view.camera = camera.orbited(ORBIT * (step + 2), 0.0)
                    mainClock.advanceTimeByFrame()
                    waitForIdle()
                }
                shapedDelta = dimensionLayoutsMeasured - shapedBefore
                counts = OrbitCounts(
                    framesDrawn = framesDrawn - drawnBefore,
                    turnedDraws = session.view.turnedDraws - turnedBefore,
                    followingChecks = session.view.followingChecks - followingBefore,
                    movingChecks = session.view.movingChecks - movingBefore,
                    evaluations = session.partsEvaluated - evalBefore,
                    meshed = session.bodiesMeshed - meshBefore,
                    highlightSets = session.view.highlighted.setsMade - setsBefore,
                    composed = PanelWork.by.toMap(),
                )
            }
            return checkNotNull(counts) to shapedDelta
        }
        val (few, fewShaped) = run(FEW)
        val (many, manyShaped) = run(MANY)
        assertEquals(0L, fewShaped, "dimension text layouts were re-measured during orbit ($FEW bodies)")
        assertEquals(0L, manyShaped, "dimension text layouts were re-measured during orbit ($MANY bodies)")
        assertEquals(0L, few.movingChecks, "picked face without origin gizmo evaluated moving handles")
        assertEquals(few, many, "orbiting with a face picked grew between $FEW and $MANY bodies")
        val allowed = setOf("SizesAndHandles", "Dimensions", "DragHandles")
        assertEquals(emptyMap(), few.composed.filterKeys { it !in allowed }, "chrome or panels composed while orbiting with a face picked")
        assertTrue(few.followingChecks <= STEPS.toLong(), "SizesAndHandles ran at most once a frame: ${few.followingChecks}")
    }

    @Test
    fun gridsCacheViewFrameInverseAndMakeNoLinesWithinACell() {
        val grids = Grids()
        val style = GridStyle(GRID_APART, 1f, Color.Gray, Color.Red, Color.Green)
        val field = GroundField.of(GroundCircle(40.0, 20.0, 45.0))
        val viewFrame = Transform.translation(Vec3(25.0, -10.0, 5.0))
        val camera = Camera(Vec3(12.3, 33.6, 0.0), 300.0, yaw = 0.2, pitch = 0.6)
        val first = assertNotNull(grids.of(Framing(camera, VIEW_WIDTH, VIEW_HEIGHT), style, field, grids.drawnFrom(viewFrame)))
        repeat(GRID_FRAMES) { frame ->
            val turned = camera.orbitedAbout(camera.target, frame * ORBIT, 0.0)
            val drawn = assertNotNull(grids.of(Framing(turned, VIEW_WIDTH, VIEW_HEIGHT), style, field, grids.drawnFrom(viewFrame)))
            assertTrue(drawn.lines === first.lines, "grid lines recreated on orbit frame $frame")
            assertTrue(drawn.shown === first.shown, "GridShown recreated on orbit frame $frame")
        }
        assertEquals(1, grids.inversesMade, "view frame inverted once across $GRID_FRAMES orbit frames")
        assertEquals(1, grids.linesMade, "grid lines built once across $GRID_FRAMES orbit frames")
    }

    private fun measureBareOrbit(count: Int): OrbitCounts {
        var counts: OrbitCounts? = null
        uiTest {
            val session = Session(documentOf(count), "parts")
            session.view.camera = VIEW
            var framesDrawn = 0
            val workspace = Workspace(session, modelDrawing = { _, _, _ -> framesDrawn++ })
            setContent { DittoScreen(workspace) }
            settle()
            val camera = session.view.camera
            val drawnBefore = framesDrawn
            val turnedBefore = session.view.turnedDraws
            val followingBefore = session.view.followingChecks
            val movingBefore = session.view.movingChecks
            val evalBefore = session.partsEvaluated
            val meshBefore = session.bodiesMeshed
            val setsBefore = session.view.highlighted.setsMade
            PanelWork.by.clear()
            repeat(STEPS) { step ->
                session.view.camera = camera.orbited(ORBIT * (step + 1), 0.0)
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            counts = OrbitCounts(
                framesDrawn = framesDrawn - drawnBefore,
                turnedDraws = session.view.turnedDraws - turnedBefore,
                followingChecks = session.view.followingChecks - followingBefore,
                movingChecks = session.view.movingChecks - movingBefore,
                evaluations = session.partsEvaluated - evalBefore,
                meshed = session.bodiesMeshed - meshBefore,
                highlightSets = session.view.highlighted.setsMade - setsBefore,
                composed = PanelWork.by.toMap(),
            )
        }
        return checkNotNull(counts)
    }

    private fun documentOf(count: Int): Document {
        val parts = (1..count).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = parts.mapIndexed { i, part ->
            PartPlace(part.id, listOf((i % ROW * PITCH).toDouble(), (i / ROW * PITCH).toDouble(), 0.0))
        }
        return Document(parts = parts, nextPart = count + 1, places = places)
    }

    /** Frames until nothing is left that would draw one of its own: what the window found behind it is drawn too. */
    private fun ComposeUiTest.settle() {
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        settleUntil("the work behind the window") { OffWindow.idle }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private companion object {
        const val FEW = 10
        const val MANY = 1_000
        const val ROW = 20
        const val PITCH = 30
        const val STEPS = 10
        const val SETTLE_FRAMES = 3
        const val ORBIT = 0.02
        const val GRID_APART = 28f
        const val GRID_FRAMES = 100
        const val VIEW_WIDTH = 1200
        const val VIEW_HEIGHT = 800
        val VIEW = Camera(Vec3(10.0, 10.0, 5.0), 80.0, yaw = 0.6, pitch = 0.5)
    }
}
