package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tapping any handle of a picked face opens its size for typing, through the one path a tap takes ([tapped]), and what
 * is typed there moves the face: every kind of face a block, a code volume, a round side, a fillet or an imported solid
 * has, picked alone or among several.
 */
class EveryHandleTypedTest {
    private fun block() = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private val imported by lazy {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "box", Frame.WORLD).orThrow()
        StepDocuments.read(StepExport.write("box", listOf(StepSolid("box", box)), "2026-11-20T00:00:00"), "box.step").document
    }

    private val cases: List<Pair<String, () -> Pair<Session, (Session) -> List<FaceKey>>>> = listOf(
        "a block's top" to { Session(block(), "b") to { s -> listOf(s.faceNamed("F1.top")) } },
        "a block's side" to { Session(block(), "b") to { s -> listOf(s.faceNamed("F1.side1")) } },
        "a block's bottom" to { Session(block(), "b") to { s -> listOf(s.faceNamed("F1.bottom")) } },
        "a round side" to {
            Session(Part().adding("post", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "20 mm")).first, "p") to
                { s -> listOf(s.faceNamed("F1.side0")) }
        },
        "a code block's top" to {
            Session(Part().adding("c", CodeFeature("val block by volume(box(40.mm, 30.mm, 20.mm))\n")).first, "c") to
                { s -> listOf(s.view.shown.faces.first { it.face.name.value.endsWith("top") }) }
        },
        "a fillet's face" to {
            val filleted = block().adding(
                "round",
                BlendFeature(listOf(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0"))), "2 mm", BlendShape.FILLET),
            ).first
            Session(filleted, "f") to { s -> listOf(s.view.shown.faces.first { it.face.name.value.startsWith("F2") }) }
        },
        "an imported solid's face" to { Session(imported, "i") to { s -> listOf(s.view.shown.faces.first()) } },
        "a code block's side" to {
            Session(Part().adding("c", CodeFeature("val block by volume(box(40.mm, 30.mm, 20.mm))\n")).first, "c") to
                { s -> listOf(s.view.shown.faces.first { it.face.normalAt(it.face.edges.first().startVertex.position).x > 0.99 }) }
        },
        "a face moved already" to {
            val session = Session(imported, "i")
            val top = { s: Session -> s.view.shown.faces.maxBy { it.face.edges.minOf { e -> e.startVertex.position.z } } }
            session.view.select(top(session))
            val (maker, handles) = checkNotNull(handlesShown(session))
            session.dragTo(maker, checkNotNull(handles.first().drag(handles.first().length + 2.0)))
            session to { s -> listOf(top(s)) }
        },
        "a combined element's face" to {
            val session = Session(
                block().adding(
                    "boss",
                    ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("5 mm", "5 mm", "20 mm")),
                ).first,
                "g",
            )
            session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
            session.group()
            session to { s -> listOf(s.view.shown.faces.maxBy { it.face.edges.minOf { e -> e.startVertex.position.z } }) }
        },
        "two blocks' tops" to {
            val two = block().adding(
                "other",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
            ).first
            Session(two, "t") to { s -> listOf(s.faceNamed("F1.top"), s.faceNamed("F2.top")) }
        },
    )

    private fun Session.faceNamed(name: String) = view.shown.faces.first { it.face.name.value == name }

    @Test
    fun everyHandleTappedOpensItsSizeAndWhatIsTypedMovesTheFace() {
        val failed = cases.flatMap { (what, make) ->
            val (session, faces) = make()
            session.view.select(Selection.Faces(faces(session)))
            val (maker, handles) = assertNotNull(handlesShown(session), "$what shows a handle")
            handles.mapNotNull { handle ->
                session.tapped(maker, listOf(handle))
                val aim = Aim(session.view.shown, Picking(session.view.shown), session.view.camera, WIDE to HIGH, SNAP)
                val (sizes, set) = typableSizes(session, aim, overOf(session, aim), LABEL, handlesShown(session))
                val size = sizes.firstOrNull { it.key == session.view.editingSize }
                    ?: return@mapNotNull "$what, ${handle.name}: no size opens"
                val now = lengthOf(size.expression, session.evaluation.parameters.inScope)
                    ?: return@mapNotNull "$what, ${handle.name}: '${size.expression}' is no length"
                val before = session.document
                set(size, startingSize(now + 1.0))
                (if (session.document == before) "$what, ${handle.name}: typing ${now + 1.0} changed nothing" else null)
                    .also { session.undo() }
            }
        }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
        assertNotEquals(0, cases.size)
    }

    private companion object {
        const val WIDE = 1600
        const val HIGH = 1000
        const val SNAP = 8f
        const val LABEL = 60f
    }
}
