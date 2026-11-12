package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.model.document.Axis
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Look
import dittocad.viewport.Painted
import dittocad.viewport.Painter
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.Work
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What the window does with a part grows no faster than the part (owner report 276): each step's work, as the objects
 * doing it count it, is counted on a part of plates with holes and on one with four times the holes, and must grow by
 * less than [SLACK] times as much as the faces do, where a step that grows with the square of the faces would grow by
 * four times as much. Work is counted, not timed, so neither the machine nor its load can move the result; the times
 * are printed beside it, and never judged.
 */
class ScalingTest {
    /** [PLATES] plates, each a volume with a hole through it and a pattern of [holes] of that hole. */
    private fun part(holes: Int): Part = (0 until PLATES).fold(Part()) { part, k ->
        val (plated, _) = part.adding(
            "plate $k",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("${holes * PITCH + 2} mm", "20 mm"),
                "10 mm",
                origin = listOf("0 mm", "${k * ACROSS} mm", "0 mm"),
            ),
        )
        val (holed, cut) = plated.adding(
            "hole $k",
            ExtrudeFeature(
                ProfileDefinition.Circle("3 mm"),
                "30 mm",
                origin = listOf("5 mm", "${k * ACROSS + 10} mm", "-10 mm"),
                operation = Operation.Cut(),
            ),
        )
        holed.adding("holes $k", PatternFeature(cut, Placement.Along(Axis.X, "$PITCH mm"), "$holes", Operation.Cut())).first
    }

    /** One step of the window's on [shown], made ready outside what is counted; each run gives the work it did. */
    private class Step(val name: String, val ready: (Scene) -> () -> Long)

    private val steps = listOf(
        Step("number every face") { shown ->
            {
                val fresh = Scene(shown.bodies)
                fresh.faces.forEach { fresh.idOf(it) }
                fresh.work.count
            }
        },
        Step("find the pickable edges and corners") { shown -> { Pickables(shown).work.count } },
        Step("make the picking") { shown -> { Picking(shown).work.count } },
        // The aim is made anew whenever the camera moves.
        Step("aim and pick under the pointer") { shown ->
            val picking = Picking(shown)
            val pickables = Pickables(shown)
            val middle = Offset(SIZE.first / 2f, SIZE.second / 2f)
            val camera = framed(shown)
            val pick = { pickables.pickAt(middle, Aim(shown, picking, camera, SIZE, SNAP), { true }, SNAP, SNAP) }
            ({ counted(shown.work, picking.work, pickables.work) { pick() } })
        },
        Step("find every face picked again after an edit") { shown ->
            val all = Selection.Faces(shown.faces)
            val pickables = Pickables(shown)
            val again = {
                val fresh = Scene(shown.bodies)
                counted(fresh.work, pickables.work) { foundAgain(all, fresh) { pickables } }
            }
            again
        },
        // Each triangle painted is a unit of work.
        Step("paint a view") { shown -> paint(shown).let { painting -> { painting().faces.size.toLong() } } },
    )

    /** The work [block] does, as [works] count it. */
    private fun counted(vararg works: Work, block: () -> Unit): Long {
        val before = works.sumOf { it.count }
        block()
        return works.sumOf { it.count } - before
    }

    /** Painting the whole of [shown], made ready. */
    private fun paint(shown: Scene): () -> Painted {
        val painter = Painter(DepthOrder.of(shown))
        val look = Look(List(shown.faces.size + 1) { null }, Rgb(0, 0, 0), LINE_WIDTH)
        val camera = framed(shown)
        // A painter gives the frame it painted last for the same view: each run turns the view a hair, so each paints.
        var turns = 0
        return { painter.paint(camera.copy(yaw = camera.yaw + TURN * (++turns % 2)), SIZE.first, SIZE.second, look) }
    }

    /** A camera that shows the whole of [shown], as the window does when a part opens, so each part is seen whole. */
    private fun framed(shown: Scene) = Camera.framing(shown.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })

    /** The quickest of [RUNS] runs of [block] after [WARMUPS], in milliseconds, for the report alone. */
    private fun best(block: () -> Long): Double {
        repeat(WARMUPS) { block() }
        return (0 until RUNS).minOf {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / NANOS_PER_MILLI
        }
    }

    @Test
    fun theWindowsWorkGrowsWithThePartNotFaster() {
        val small = Session(Document.of(part(HOLES)), "small")
        val large = Session(Document.of(part(HOLES * GROWTH)), "large")
        val faces = small.view.shown.faces.size to large.view.shown.faces.size
        assertTrue(faces.second >= faces.first * (GROWTH - 1), "the large part has $faces faces")
        val faceGrowth = faces.second.toDouble() / faces.first
        val grown = steps.map { step ->
            val (few, many) = listOf(small, large).map { step.ready(it.view.shown) }
            val work = few() to many()
            assertTrue(work.first > 0, "${step.name}: no work is counted")
            val growth = work.second.toDouble() / work.first / faceGrowth
            val times = "%.3f to %.3f ms".format(best(few), best(many))
            Triple(step.name, growth, "${work.first} to ${work.second} steps of work ($times)")
        }
        val triangles = listOf(small, large).map { DepthOrder.of(it.view.shown).triangleCount }
        val report = grown.joinToString("\n") { (name, growth, detail) ->
            "  $name: ${"%.2f".format(growth)} times the faces' growth, of ${"%.1f".format(SLACK)} at most: $detail"
        }
        println("Four times the holes (${faces.first} to ${faces.second} faces, $triangles triangles):\n$report")
        assertTrue(grown.all { it.second < SLACK }, "a step's work grows faster than the part:\n$report")
    }

    private companion object {
        const val PLATES = 3
        const val HOLES = 40
        const val GROWTH = 4
        const val PITCH = 8
        const val ACROSS = 30
        const val SNAP = 8f
        const val LINE_WIDTH = 1.5
        const val TURN = 1e-3
        val SIZE = 1600 to 1000
        const val WARMUPS = 3
        const val RUNS = 5

        // Work growing as the faces do is 1; as their square, about four. One and a half allows for n log n.
        const val SLACK = 1.5
        const val NANOS_PER_MILLI = 1e6
    }
}
