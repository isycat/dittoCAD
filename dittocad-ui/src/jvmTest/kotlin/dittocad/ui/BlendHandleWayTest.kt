package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performMouseInput
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The arrow on a fillet's or a chamfer's face points out of the solid, as every face's does, and the face goes the way
 * it is dragged: pulled out, an outside one gets smaller and an inside one larger. The same as it is made, picked by its
 * face or as the element, one or several at once, its own or a file's.
 */
@OptIn(ExperimentalTestApi::class)
class BlendHandleWayTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first

    // The block with half its top cut 10 deep: a step, its inside corner an edge.
    private val stepped = block.adding(
        "step",
        ExtrudeFeature(
            ProfileDefinition.Rectangle("20 mm", "40 mm"),
            "10 mm",
            origin = listOf("20 mm", "0 mm", "10 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private fun edge(first: String, second: String) = EdgeReference(FaceReference(first), FaceReference(second))

    private fun outside(shape: BlendShape, vararg edges: EdgeReference) =
        Session(block.adding("blend", BlendFeature(edges.toList(), "4 mm", shape)).first, "outside")

    private fun inside(shape: BlendShape): Session {
        val session = Session(stepped, "inside")
        val solid = session.evaluation.solids.values.single()
        val corner = solid.edges.single { it.midpoint.distanceTo(Vec3(20.0, 20.0, 10.0)) < NEAR }
        val (first, second) = solid.facesOn(corner).map { it.name.value }
        return Session(stepped.adding("blend", BlendFeature(listOf(edge(first, second)), "4 mm", shape)).first, "inside")
    }

    private fun Session.blendFaces(): List<FaceKey> {
        val made = part.features.last { it.definition is BlendFeature }.id.value
        return scene.faces.filter { it.face.name.value.startsWith("$made[") }
    }

    private fun Session.made() = Selection.Feature(part.features.last().id)

    private fun Session.sizes() = part.features.mapNotNull { it.definition as? BlendFeature }
        .map { assertNotNull(evaluateExpression(it.size, emptyMap()).valueOrNull()).value }

    private fun Session.within(point: Vec3) = evaluation.solids.values
        .any { it.locate(point, Tolerance.DEFAULT) == Containment.INSIDE }

    /** Every handle shown points from inside the solid out of it. */
    private fun pointOut(what: String, session: Session): List<Handle> {
        val (_, handles) = assertNotNull(handlesShown(session), "$what shows its arrow")
        assertTrue(handles.isNotEmpty(), "$what shows its arrow")
        handles.forEach { handle ->
            assertTrue(session.within(handle.at - handle.direction * STEP), "$what: the solid is behind its arrow at ${handle.at}")
            assertTrue(!session.within(handle.at + handle.direction * STEP), "$what: its arrow at ${handle.at} points out of the solid")
        }
        return handles
    }

    /** What [pick] picks points out, and pulled out the face comes along, its size [larger] or smaller. */
    private fun pulledOut(what: String, session: Session, larger: Boolean, pick: Session.() -> Selection) {
        listOf(PULL, -PULL).forEach { by ->
            session.view.select(session.pick())
            pointOut(what, session)
            val (maker, handles) = assertNotNull(handlesShown(session))
            val before = session.sizes()
            val handle = handles.first()
            session.dragTo(maker, assertNotNull(handle.drag(handle.length + by) { "$it mm" }, "$what drags"))
            assertEquals(emptyList(), session.evaluation.problems, what)
            assertTrue(session.sizes().zip(before).any { (now, was) -> if (larger == by > 0) now > was + NEAR else now < was - NEAR }, what)
            val there = handle.at + handle.direction * by
            assertTrue(session.within(there - handle.direction * LOOSE), "$what: the face went no less than $by mm along its arrow")
            assertTrue(!session.within(there + handle.direction * LOOSE), "$what: the face went no more than $by mm along its arrow")
            session.view.select(session.pick())
            pointOut(what, session)
            session.undo()
        }
    }

    @Test
    fun anOutsideOnesArrowPointsOutAndPulledOutItGetsSmaller() = BlendShape.entries.forEach { shape ->
        val upright = edge("F1.side0", "F1.side1")
        outside(shape, upright).let { session ->
            pulledOut("an outside $shape by its face", session, larger = false) { Selection.Faces(blendFaces()) }
            pulledOut("an outside $shape by its element", session, larger = false) { made() }
        }
    }

    @Test
    fun anInsideOnesArrowPointsOutAndPulledOutItGetsLarger() = BlendShape.entries.forEach { shape ->
        inside(shape).let { session ->
            pulledOut("an inside $shape by its face", session, larger = true) { Selection.Faces(blendFaces()) }
            pulledOut("an inside $shape by its element", session, larger = true) { made() }
        }
    }

    @Test
    fun aWholeRimsArrowsPointOutAsItIsMade() = listOf(Commands.FILLET, Commands.CHAMFER).forEach { command ->
        listOf(
            "a block's" to ProfileDefinition.Rectangle("40 mm", "40 mm"),
            "a post's" to ProfileDefinition.Circle("20 mm"),
        ).forEach { (what, profile) ->
            val session = Session(Part().adding("block", ExtrudeFeature(profile, "20 mm")).first, "rim")
            session.view.select(session.scene.faces.single { it.face.name.value == "F1.top" })
            assertTrue(Workspace(session).runCommand(command))
            assertEquals<Selection>(session.made(), session.view.selection, "as it is made")
            pulledOut("$what rim as it is made", session, larger = false) { made() }
        }
    }

    @Test
    fun severalPickedAtOncePointOutAndGoTogether() {
        val session = Session(
            block.adding("one", BlendFeature(listOf(edge("F1.side0", "F1.side1")), "4 mm")).first
                .adding("two", BlendFeature(listOf(edge("F1.side2", "F1.side3")), "6 mm")).first,
            "two",
        )
        fun Session.rounds() = Selection.Faces(scene.faces.filter { it.face.surface is Cylinder })
        session.view.select(session.rounds())
        assertEquals(2, pointOut("two fillets", session).size)
        pulledOut("two fillets", session, larger = false) { rounds() }
        session.view.select(session.rounds())
        val (maker, handles) = assertNotNull(handlesShown(session))
        session.dragTo(maker, assertNotNull(handles.first().let { it.drag(it.length + PULL) }))
        assertTrue(session.sizes().let { (one, two) -> one < 4.0 && two < 6.0 }, "both got smaller: ${session.sizes()}")
        session.undo()
        session.view.select(session.rounds())
        // Its size typed is the fillet's own, not how far its face stands from the edge.
        val shown = assertNotNull(handlesShown(session))
        session.view.editingSize = tapKeyOf(shown.second.first())
        val (size, set) = assertNotNull(tappedSize(session, shown, emptyList()))
        assertEquals("4 mm", size.expression)
        set("5 mm")
        assertEquals(5.0, session.sizes().first(), NEAR)
    }

    @Test
    fun aFilesFilletsArrowPointsOut() {
        val plate = Solids.box(Vec3(40.0, 30.0, 10.0), "plate", Frame.WORLD).orThrow()
        val rounded = Blends.fillet(plate, plate.edges.filter { abs(it.midpoint.z - 5.0) < NEAR }.take(1), 4.0, "round").orThrow()
        val step = StepExport.write("plate", listOf(StepSolid("plate", rounded)), "2026-12-01T00:00:00")
        val read: Document = StepDocuments.read(step, "plate.step").document
        val session = Session(read, "plate")
        pulledOut("a file's fillet", session, larger = false) { Selection.Faces(scene.faces.filter { it.face.surface is Cylinder }) }
    }

    @Test
    fun draggedByThePointerTheFaceFollowsAndItsSizeNeverRunsPastNothing() = uiTest {
        val session = outside(BlendShape.FILLET, edge("F1.side0", "F1.top"))
        session.view.select(session.blendFaces().single())
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val along = assertNotNull(onScreen(assertNotNull(handlesShown(session)).second.single(), session.view.camera, WIDE, WIDE)).along
        fun dragged(by: Float): Double {
            onNode(hasTestTag("$DRAG_HANDLE:${HandleName.RADIUS}")).performMouseInput {
                moveTo(center)
                press()
                repeat(DRAG_STEPS) { moveBy(Offset(along.x, along.y) * (by / DRAG_STEPS)) }
                release()
            }
            waitForIdle()
            return session.sizes().single()
        }
        val larger = dragged(-NUDGE)
        assertTrue(larger > 4.0, "pushed in, it gets larger: $larger")
        session.undo()
        waitForIdle()
        val smaller = dragged(NUDGE)
        assertTrue(smaller < 4.0 && smaller > 0.0, "pulled out, it gets smaller: $smaller")
        val least = dragged(FAR)
        assertTrue(least > 0.0 && least <= smaller, "pulled far past the edge, it stops above nothing: $least")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    private companion object {
        const val NEAR = 1e-6
        const val LOOSE = 0.02
        const val STEP = 0.05
        const val PULL = 0.4
        const val WIDE = 1000
        const val DRAG_STEPS = 6
        const val NUDGE = 12f
        const val FAR = 400f
    }
}
