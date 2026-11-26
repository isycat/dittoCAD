package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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
import kotlin.math.abs
import kotlin.test.Test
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
        Grids().of(Framing(session.view.worldCamera, 1600, 900), style, session.viewFrame().inverse())

    /** Each line, carried from where it is drawn into the world, lies on the ground; the X axis on X, the Y axis on Y. */
    private fun onWorldGround(session: Session) {
        val frame = session.viewFrame()
        val grid = grid(session)
        grid.lines.forEach { line ->
            val (from, to) = frame.point(line.from) to frame.point(line.to)
            assertTrue(abs(from.z) <= NEAR && abs(to.z) <= NEAR, "a grid line lies off the world's ground: $from to $to")
            if (line.argb == Color.Red.toArgb()) assertTrue(abs(from.y) <= NEAR && abs(to.y) <= NEAR, "the X axis is off X: $from")
            if (line.argb == Color.Green.toArgb()) assertTrue(abs(from.x) <= NEAR && abs(to.x) <= NEAR, "the Y axis is off Y: $from")
        }
        assertTrue(grid.lines.any { it.argb == Color.Red.toArgb() }, "the X axis is drawn")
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
}

private const val NEAR = 1e-6
