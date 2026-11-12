package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.model.document.Axis
import dittocad.model.document.Document
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What the window does with a part grows no faster than the part (owner report 276): each step is timed on a part of
 * plates with holes and on one with four times the holes, and must take less than [LIMIT] times as long, where a step
 * that grows with the square of the faces would take sixteen.
 */
class ScalingTest {
    /** [PLATES] plates, each a volume with a hole through it and a pattern of [holes] of that hole. */
    private fun part(holes: Int): Part = (0 until PLATES).fold(Part()) { part, k ->
        val (plated, _) = part.adding(
            "plate $k",
            FeatureDefinition.Extrude(
                ProfileDefinition.Rectangle("${holes * PITCH + 2} mm", "20 mm"),
                "10 mm",
                origin = listOf("0 mm", "${k * ACROSS} mm", "0 mm"),
            ),
        )
        val (holed, cut) = plated.adding(
            "hole $k",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("3 mm"),
                "30 mm",
                origin = listOf("5 mm", "${k * ACROSS + 10} mm", "-10 mm"),
                operation = Operation.Cut(),
            ),
        )
        holed.adding("holes $k", FeatureDefinition.Pattern(cut, Placement.Along(Axis.X, "$PITCH mm"), "$holes", Operation.Cut())).first
    }

    /**
     * One step of the window's on [shown], made ready outside the timing; the step itself is what is timed. Where its
     * work is counted, by [amount] of it, the time is taken per unit of that work, and the work must grow no faster than
     * the part.
     */
    private class Step(val name: String, val amount: ((Scene) -> Int)? = null, val ready: (Scene) -> () -> Unit)

    private val steps = listOf(
        Step("number every face") { shown -> { Scene(shown.bodies).let { fresh -> fresh.faces.forEach { fresh.idOf(it) } } } },
        Step("find the pickable edges and corners") { shown -> { Pickables(shown) } },
        Step("make the picking") { shown -> { Picking(shown) } },
        // The aim is made anew whenever the camera moves.
        Step("aim and pick under the pointer") { shown ->
            val picking = Picking(shown)
            val pickables = Pickables(shown)
            val middle = Offset(SIZE.first / 2f, SIZE.second / 2f)
            val camera = framed(shown)
            ({ pickables.pickAt(middle, Aim(shown, picking, camera, SIZE, SNAP), { true }, SNAP, SNAP) })
        },
        Step("find every face picked again after an edit") { shown ->
            val all = Selection.Faces(shown.faces)
            val pickables = Pickables(shown)
            ({ foundAgain(all, Scene(shown.bodies)) { pickables } })
        },
        // Per triangle painted: a bigger frame outgrows the processor's caches, which slows each triangle less than twice.
        Step("paint a view", amount = { shown -> paint(shown)().faces.size }) { shown -> paint(shown).let { painting -> { painting() } } },
    )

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

    private fun best(block: () -> Unit): Double {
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
        val grown = steps.map { step ->
            val (few, many) = listOf(small, large).map { step.ready(it.view.shown) }
            // Both warmed before either is timed, so the first timed is not the one the JIT is still compiling.
            repeat(WARMUPS) {
                few()
                many()
            }
            val work = step.amount?.let { amount -> listOf(small, large).map { amount(it.view.shown).toDouble() } }
            val workGrowth = work?.let { it[1] / it[0] } ?: 1.0
            assertTrue(workGrowth < LIMIT, "${step.name}: its work grows $workGrowth times, $work")
            // Timed again, up to [ATTEMPTS] times, while it seems to grow too fast: a busy machine slows a run, never speeds one.
            fun timed(): Triple<String, Double, String> {
                val (fewMillis, manyMillis) = best(few) to best(many)
                val per = if (work == null) "" else ", per unit of work"
                val ratio = manyMillis / fewMillis.coerceAtLeast(FLOOR) / workGrowth * (if (work == null) 1.0 else GROWTH.toDouble())
                return Triple(step.name, ratio, "%.3f to %.3f ms%s".format(fewMillis, manyMillis, per))
            }
            val limit = if (work == null) LIMIT else WORK_LIMIT
            var kept = timed()
            repeat(ATTEMPTS - 1) { if (kept.second >= limit) timed().let { if (it.second < kept.second) kept = it } }
            Triple(kept, limit, kept.second < limit)
        }
        val triangles = listOf(small, large).map { DepthOrder.of(it.view.shown).triangleCount }
        val report = grown.joinToString("\n") { (timing, limit, _) ->
            "  ${timing.first}: ${"%.1f".format(timing.second)} times of ${"%.0f".format(limit)} at most, ${timing.third}"
        }
        println("Four times the holes (${faces.first} to ${faces.second} faces, $triangles triangles):\n$report")
        assertTrue(grown.all { it.third }, "a step grows faster than the part:\n$report")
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
        const val WARMUPS = 5
        const val RUNS = 7
        const val ATTEMPTS = 3

        // Linear growth is four times; quadratic, sixteen. Eight allows for a loaded machine and n log n.
        const val LIMIT = 8.0

        // Work counted is timed per unit of it, as if it grew four times: a frame four times the size outgrows the
        // processor's caches and slows each unit of work by up to twice, so twelve; four times slower per unit is sixteen.
        const val WORK_LIMIT = 12.0

        // A step quicker than this on the small part is timed against this, so timer noise cannot make a ratio.
        const val FLOOR = 0.05
        const val NANOS_PER_MILLI = 1e6
    }
}
