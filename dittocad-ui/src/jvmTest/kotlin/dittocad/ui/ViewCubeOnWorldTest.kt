package dittocad.ui

import androidx.compose.ui.graphics.Color
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepProduct
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.StepUse
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.Framing
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The view cube and the grid show the world's axes, wherever the part the view is drawn from stands. The view keeps one
 * camera, in the world's frame; the camera the model is drawn with is carried from it into the frame it is drawn in, so
 * opening, entering and leaving parts, and the frame changing as a file loads, never change what the cube or the grid
 * show for a given camera. Drawn from the tilted first part's frame, the cube showed that part's axes against the
 * grid's on the RC buggy and Support Wabeco right as they opened. A view the cube or a view command turns to is the
 * world's. Looked at whole, the model is drawn in the world's frame; in a part, in that part's.
 */
class ViewCubeOnWorldTest {
    private val spring = StepProduct("spring", listOf(StepSolid("spring", Solids.box(Vec3(10.0, 10.0, 30.0), "spring").orThrow())))
    private val base = StepProduct("base", listOf(StepSolid("base", Solids.box(Vec3(200.0, 150.0, 20.0), "base").orThrow())))

    /** A stand whose first part, a spring, stands 300 mm up and turned about a slanted axis; its base on the ground. */
    private val text = run {
        val high = Frame(Vec3(40.0, -25.0, 300.0), Vec3(0.0, 0.6, 0.8), Vec3(0.0, -0.8, 0.6))
        val root = StepProduct(
            "stand",
            uses = listOf(StepUse(spring, "spring", high), StepUse(base, "base", Frame(Vec3.ZERO, Vec3.X, Vec3.Y))),
        )
        StepExport.writeTree(root, "2026-11-26T00:00:00")
    }

    private fun session() = Session(checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step")), "stand")

    private fun same(a: Vec3, b: Vec3) = (a - b).length <= NEAR

    /** The cube's camera, the world's, looks, and has its right and up, the way the model is drawn in the world. */
    private fun cubeAgrees(session: Session, where: String) {
        val (camera, frame) = session.view.camera to session.viewFrame()
        val cube = session.view.worldCamera
        assertTrue(cube.turn == Transform.IDENTITY, "$where: the cube's camera is in the world's frame")
        assertTrue(same(cube.facing, frame.direction(camera.facing)), "$where: the cube looks the way the view does in the world")
        assertTrue(same(cube.up, frame.direction(camera.up)), "$where: the cube's up is the view's in the world")
        assertTrue(same(cube.right, frame.direction(camera.right)), "$where: the cube's right is the view's in the world")
        assertTrue(same(cube.eye, frame.point(camera.eye)), "$where: the eye is where the view's is in the world")
    }

    /** Turned to [view] as the cube turns it, the view looks from that way of the world's. */
    private fun turnsToWorlds(session: Session, view: StandardView) {
        session.view.turnToWorlds(view.direction)
        val turned = session.view.camera.turnedTo(checkNotNull(session.view.turning), session.view.turningRight)
        session.view.camera = turned
        session.view.turning = null
        val looks = session.viewFrame().direction(turned.facing)
        assertTrue(same(looks, view.direction.normalized()), "${view.title}: looks from ${view.direction} of the world's, not $looks")
    }

    @Test
    fun theCubeShowsTheWorldsAxesAsTheAssemblyOpens() {
        val session = session()
        cubeAgrees(session, "opened")
        session.view.enterPart(session.document.parts.first().id)
        assertTrue(session.viewFrame().direction(Vec3.Z).z < 0.9, "in the spring, the view is drawn from the tilted spring")
        cubeAgrees(session, "in the spring")
        listOf(StandardView.TOP, StandardView.FRONT, StandardView.ISOMETRIC).forEach { turnsToWorlds(session, it) }
        cubeAgrees(session, "turned")
    }

    /** Entering and leaving every part, the world's camera, and the grid it lays, are the same. */
    @Test
    fun noFrameTheModelIsDrawnFromChangesTheCubeOrTheGrid() {
        val session = session()
        val world = session.view.worldCamera.orbited(0.8, 0.3)
        session.view.camera = session.view.camera.orbited(0.8, 0.3)
        assertTrue(same(world.facing, session.view.worldCamera.facing), "an orbit turns the world's camera as asked")
        val grid = gridInWorld(session)
        (session.document.parts.map { it.id } + null).forEach { part ->
            session.view.enterPart(part)
            assertEquals(world.yaw, session.view.worldCamera.yaw, "in $part: yaw")
            assertEquals(world.pitch, session.view.worldCamera.pitch, "in $part: pitch")
            assertTrue(same(world.eye, session.view.worldCamera.eye), "in $part: the eye stays")
            assertEquals(grid, gridInWorld(session), "in $part: the grid lies where it did")
        }
    }

    /** The grid's lines carried back into the world's frame, rounded to a micrometre. */
    private fun gridInWorld(session: Session): List<String> {
        val frame = session.viewFrame()
        val lines = checkNotNull(
            Grids().of(
                Framing(session.view.worldCamera, 1600, 900),
                style,
                GroundField.of(GroundCircle(0.0, 0.0, 100.0)),
                frame.inverse(),
            ),
        ).lines

        // A zero is written the same whichever side a turn's rounding left it on.
        fun Double.rounded() = "%.3f".format(this).let { if (it == "-0.000") "0.000" else it }
        fun Vec3.shown() = "${x.rounded()} ${y.rounded()} ${z.rounded()}"
        return lines.map { "${frame.point(it.from).shown()} ${frame.point(it.to).shown()} ${it.argb}" }
    }

    private val style = GridStyle(28f, 1f, Color.Gray, Color.Red, Color.Green)

    @Test
    fun theCubeShowsTheWorldsAxesInEveryPart() {
        val session = session()
        (session.document.parts.map { it.id } + null).forEach { part ->
            session.view.enterPart(part)
            cubeAgrees(session, "in $part")
            turnsToWorlds(session, StandardView.TOP)
            cubeAgrees(session, "in $part, from the top")
        }
    }
}

private const val NEAR = 1e-9
