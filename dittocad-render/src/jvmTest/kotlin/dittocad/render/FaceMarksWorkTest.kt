package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MarkRuns
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDTH = 320
private const val HEIGHT = 200

/** The bodies drawn after the one edited, as every other part is while one is edited in place. */
private const val OTHERS = 60

/** Edits of the one body, as dragging a chamfer makes them. */
private const val EDITS = 8

private val LIT = Mark(Rgb(212, 187, 255), 0.6)

/**
 * The faces asked their marks as a frame's look is written to the GPU, counted: those of the bodies whose marks may be
 * others alone. Each step of the RC buggy's chamfer edit asked every face of every other part its mark (2026-11-27).
 */
class FaceMarksWorkTest {
    private fun body(index: Int, height: Double = 40.0): SceneBody {
        val at = Frame(Vec3((index % 8) * 70.0, (index / 8) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, height, "part $index", at).orThrow()
        return SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private val others = SceneBodies((1..OTHERS).map { body(it) })
    private val camera = Camera.framing(others.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })

    private fun frame(scene: Scene, marks: List<Mark?>) = ModelFrame(
        scene,
        emptyList(),
        Look(marks, Rgb(14, 15, 18), 1.0),
        Framing(camera, WIDTH, HEIGHT),
        Backdrop(BACKGROUND, null),
        emptyList(),
    )

    @Test
    fun anEditStepAsksTheEditedBodysFacesAloneTheirMarks() {
        val view = OffscreenView()
        var scene = Scene(listOf(body(0)), others)
        val afterMarks = ByBody(scene.bodies.drop(1).map { arrayOfNulls<Mark>(it.mesh.faces.size) })
        view.drawOnly(frame(scene, Joined(ByBody(listOf(arrayOfNulls(scene.own.single().mesh.faces.size))), afterMarks)))
        for (edit in 1..EDITS) {
            // The edited body made anew, a face of it lit; the others marked as they were, by the very marks.
            scene = Scene(listOf(body(0, 40.0 + edit)), others)
            val faces = scene.own.single().mesh.faces.size
            val asked = view.faceMarksAsked
            view.drawOnly(frame(scene, Joined(ByBody(listOf(arrayOfNulls<Mark>(faces).also { it[0] = LIT })), afterMarks)))
            assertEquals(faces.toLong(), view.faceMarksAsked - asked, "edit $edit asks the edited body's $faces faces alone")
        }
        // Another body lit: its faces are asked, and the edited body's, whose marks are made anew; no other's.
        val faces = scene.own.single().mesh.faces.size
        val lit = scene.bodies[5].mesh.faces.size
        val marks = afterMarks.with(4, arrayOfNulls<Mark>(lit).also { it[0] = LIT })
        val asked = view.faceMarksAsked
        view.drawOnly(frame(scene, Joined(ByBody(listOf(arrayOfNulls(faces))), marks)))
        assertEquals((faces + lit).toLong(), view.faceMarksAsked - asked, "lighting a face of another body asks that body's faces")
    }

    /** Marks a body at a time, each body's its own array: alike over a body whose array is the very one. */
    private class ByBody(val bodies: List<Array<Mark?>>) :
        AbstractList<Mark?>(),
        MarkRuns {
        val firsts = bodies.runningFold(0) { first, faces -> first + faces.size }
        override val size: Int get() = firsts.last()

        override fun get(index: Int): Mark? {
            val at = firsts.indexOfLast { it <= index }
            return bodies[at][index - firsts[at]]
        }

        fun with(at: Int, marks: Array<Mark?>) = ByBody(bodies.toMutableList().also { it[at] = marks })

        override fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean {
            if (other !is ByBody) return false
            val at = firsts.indexOfLast { it <= first }
            return firsts[at + 1] > last && other.firsts == firsts && other.bodies[at] === bodies[at]
        }
    }

    /** The background's mark and [own]'s, then [after]'s, as a scene's own faces are marked before the others'. */
    private class Joined(val own: ByBody, val after: ByBody) :
        AbstractList<Mark?>(),
        MarkRuns {
        override val size: Int get() = 1 + own.size + after.size

        override fun get(index: Int): Mark? = when {
            index == 0 -> null
            index <= own.size -> own[index - 1]
            else -> after[index - 1 - own.size]
        }

        override fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean = when {
            other !is Joined || other.own.size != own.size -> false
            last <= own.size -> first >= 1 && own.markedAs(other.own, first - 1, last - 1)
            first > own.size -> after.markedAs(other.after, first - 1 - own.size, last - 1 - own.size) ||
                (after === other.after && first == own.size + 1 && last == size - 1)
            else -> false
        }
    }
}
