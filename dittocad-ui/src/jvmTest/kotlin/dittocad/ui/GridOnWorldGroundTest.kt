package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.isycat.compose.ditto.GridLook
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepProduct
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.StepUse
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.Framing
import dittocad.viewport.GridLines
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The grid lies on the world's ground, its axes on the world's X and Y, wherever the part the view is drawn from stands.
 * Drawn in that part's frame, it ran through the middle of Support Wabeco, whose first part stands high up in it, and
 * turned with the RC buggy's first part once the file loaded and the view went to that part's frame.
 */
class GridOnWorldGroundTest {
    private val spring = StepProduct("spring", listOf(StepSolid("spring", Solids.box(Vec3(10.0, 10.0, 30.0), "spring").orThrow())))
    private val base = StepProduct("base", listOf(StepSolid("base", Solids.box(Vec3(200.0, 150.0, 20.0), "base").orThrow())))

    /** A stand whose first part, a spring, stands 300 mm up and turned about a slanted axis; its base on the ground. */
    private val text = run {
        val high = Frame(Vec3(40.0, -25.0, 300.0), Vec3(0.0, 0.6, 0.8), Vec3(0.0, -0.8, 0.6))
        val root = StepProduct(
            "stand",
            uses = listOf(StepUse(spring, "spring", high), StepUse(base, "base", Frame(Vec3.ZERO, Vec3.X, Vec3.Y))),
        )
        StepExport.writeTree(root, "2026-11-20T00:00:00")
    }

    private val style = GridStyle(28f, 1f, Color.Gray, Color.Red, Color.Green)

    private fun session() = Session(checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step")), "stand")

    private fun grid(session: Session): GridLines =
        checkNotNull(Grids().of(Framing(session.view.worldCamera, 1600, 900), style, AROUND, session.viewFrame().inverse()))

    /** Each line, carried from where it is drawn into the world, lies on the ground; the X axis on X, the Y axis on Y. */
    private fun onWorldGround(session: Session) {
        val frame = session.viewFrame()
        val grid = grid(session)
        val xAxis = Color.Red.copy(alpha = GridLook.axis(style.opacity)).toArgb()
        val yAxis = Color.Green.copy(alpha = GridLook.axis(style.opacity)).toArgb()
        grid.lines.forEach { line ->
            val (from, to) = frame.point(line.from) to frame.point(line.to)
            assertTrue(abs(from.z) <= NEAR && abs(to.z) <= NEAR, "a grid line lies off the world's ground: $from to $to")
            if (line.argb == xAxis) assertTrue(abs(from.y) <= NEAR && abs(to.y) <= NEAR, "the X axis is off X: $from")
            if (line.argb == yAxis) assertTrue(abs(from.x) <= NEAR && abs(to.x) <= NEAR, "the Y axis is off Y: $from")
        }
        assertTrue(grid.lines.any { it.argb == xAxis }, "the X axis is drawn")
        assertTrue(abs(frame.point(grid.centre).z) <= NEAR, "the grid fades from a point on the ground")
    }

    @Test
    fun anAssemblysGridLiesOnTheWorldsGroundNotItsFirstParts() {
        val session = session()
        assertTrue(!session.view.inPart, "the assembly opens looked at whole")
        onWorldGround(session)
        session.view.enterPart(session.document.parts.first().id)
        assertTrue(session.viewFrame().translation.z > 100.0, "in the spring, the view is drawn from the spring, high up")
        onWorldGround(session)
    }

    /** Wherever the view goes, into the spring, the base, and back to the whole, the grid stays on the world's ground. */
    @Test
    fun theGridStaysOnTheGroundAsTheViewMoves() {
        val session = session()
        session.document.parts.forEach { part ->
            session.view.enterPart(part.id)
            onWorldGround(session)
        }
        session.view.enterPart(null)
        onWorldGround(session)
    }

    /**
     * Its field is round the parts that show, worked out as one of them is hidden or shown and never for the camera; and
     * with the setting off there is none.
     */
    @Test
    fun theFieldIsRoundThePartsShownAndTheCameraNeverMakesItAgain() = uiTest {
        val session = session()
        val workspace = Workspace(session)
        var drawn: GridLines? = null
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides ModelDrawing { _, frame, _ -> drawn = frame.backdrop.grid }) {
                Viewport(session, menu = {}, opens = { _, _ -> })
            }
        }
        waitForIdle()
        waitUntil { drawn?.shown != null }
        val field = checkNotNull(drawn?.shown).field
        assertEquals(1f, field.at(100.0, 75.0), "full round the base")
        assertEquals(0f, field.at(100.0 + 125.0 * 4.2, 75.0), "and none past four times as far as it reaches")
        val made = session.view.gridFields
        repeat(ORBITS) {
            session.view.camera = session.view.camera.orbited(0.05, 0.01).let { it.copy(distance = it.distance * 1.01) }
            waitForIdle()
        }
        assertEquals(made, session.view.gridFields, "turned and zoomed, it is the field it was")
        assertSame(field, checkNotNull(drawn?.shown).field)
        session.view.setHidden(Showing(session.view.drawing.bodiesOf(session.document.parts.last().id)), true)
        waitForIdle()
        assertTrue(checkNotNull(drawn?.shown).field.side < field.side / 2, "the base hidden, it is round the spring alone")
        workspace.viewing.dynamicGrid = false
        waitForIdle()
        assertNull(checkNotNull(drawn).shown, "falling off from under the camera")
    }
}

private const val ORBITS = 40

private val AROUND = GroundField.of(GroundCircle(0.0, 0.0, 100.0))
private const val NEAR = 1e-6
