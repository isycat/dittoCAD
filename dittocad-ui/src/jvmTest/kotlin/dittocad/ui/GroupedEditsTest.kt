package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A face made by something inside a composite element is changed by changing that, from outside the element as from
 * inside, and what no edit can do is made after the element. With its contents locked, nothing outside it changes them
 * or lands among them; the element open for editing, they change as ever.
 */
class GroupedEditsTest {
    private val disc = ExtrudeFeature(ProfileDefinition.Circle("20 mm"), "10 mm")
    private val bore = ExtrudeFeature(
        ProfileDefinition.Circle("5 mm"),
        "-20 mm",
        origin = listOf("0 mm", "0 mm", "15 mm"),
        operation = Operation.Cut(),
    )
    private val wide = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")
    private val beside = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "30 mm"), "10 mm", origin = listOf("30 mm", "0 mm", "0 mm"))
    private val across = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "30 mm", origin = listOf("35 mm", "10 mm", "-10 mm"))

    /** [volumes] made in a composite "boss", itself in [deep] more composites. */
    private fun grouped(vararg volumes: Pair<String, ExtrudeFeature>, deep: Int = 0): Session {
        val (part, inner) = (0..deep).fold(Part() to null as ElementId?) { (part, parent), at -> part.addingElement("boss $at", parent) }
        return Session(
            Document.of(
                volumes.fold(part) { made, (name, volume) ->
                    made.adding(name, volume, element = inner).first
                },
            ),
            "grouped",
        )
    }

    private fun boss(deep: Int = 0) = grouped("disc" to disc, "bore" to bore, deep = deep)

    private fun Session.boss(at: Int = 0) = part.elements.single { it.name == "boss $at" }.id

    private fun Session.named(name: String) = part.features.single { it.name == name }

    private fun Session.wall(): FaceKey = scene.faces.first { makerOf(it) == named("bore").id && it.face.surface is Cylinder }

    private fun Session.radius() = (named("bore").definition as ExtrudeFeature).let { (it.profile as ProfileDefinition.Circle).radius }

    private fun Session.volume() = evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    private fun Session.facing(maker: String, direction: Vec3) = scene.faces.first { key ->
        makerOf(key) == named(maker).id && key.face.surface is Plane &&
            key.face.normalAt(key.face.edges.first().startVertex.position).dot(direction) > 0.99
    }

    private fun Session.drag(face: FaceKey, by: Double) {
        view.select(face)
        assertTrue(dragPickedFace(by), "the face drags")
        assertEquals(emptyList(), evaluation.problems)
    }

    @Test
    fun aBoresWallDraggedFromOutsideItsGroupChangesTheBore() {
        listOf(0, 2).forEach { deep ->
            val inside = boss(deep).also { it.view.enter(it.boss(deep)) }
            inside.drag(inside.wall(), 2.0)
            val session = boss(deep)
            session.drag(session.wall(), 2.0)
            assertEquals(listOf("disc", "bore"), session.part.features.map { it.name }, "nothing added")
            assertEquals(inside.part, session.part, "as with the group open")
            assertTrue(session.radius() != "5 mm")
        }
    }

    @Test
    fun aGroupedVolumesFaceShowsTheSizeThatMadeIt() {
        val session = boss()
        session.view.select(session.wall())
        assertEquals(session.named("bore").id, session.featureShownFor(session.view.selection))
        assertNotNull(session.faceSizeFields(session.wall()).firstOrNull { it.second != null }, "a size to type")
        session.setContentsLocked(session.boss(), true)
        assertNull(session.featureShownFor(session.view.selection), "locked in the group, none is shown")
    }

    @Test
    fun withItsContentsLockedADragLandsAfterTheGroup() {
        listOf(0, 1).forEach { deep ->
            val session = boss(deep)
            session.setContentsLocked(session.boss(), true)
            val before = session.part
            val volume = session.volume()
            session.drag(session.wall(), 2.0)
            assertEquals(before.features, session.part.features.take(before.features.size), "the contents as they were")
            val added = session.part.features.last()
            assertTrue(added.definition is FaceMoveFeature)
            assertNull(added.element, "after the outermost locked group, not in it")
            // Out of the material's side, the wall goes 2 mm nearer the bore's axis.
            assertEquals(PI * (25.0 - 9.0) * 10.0, session.volume() - volume, 1.0, "the bore's wall moved")
            session.drag(session.wall(), 1.0)
            assertEquals(before.features.size + 1, session.part.features.size, "dragged again, the same one changes")
        }
    }

    @Test
    fun aLockedGroupOpenForEditingChangesInside() {
        val session = boss()
        session.setContentsLocked(session.boss(), true)
        session.view.enter(session.boss())
        session.drag(session.wall(), 2.0)
        assertEquals(2, session.part.features.size)
        assertTrue(session.radius() != "5 mm")
    }

    @Test
    fun whateverWouldChangeLockedContentsFromOutsideIsRefused() {
        val session = boss()
        val group = session.boss()
        session.setContentsLocked(group, true)
        assertEquals("Turn Lock contents on for boss 0", session.undoSteps.first())
        val before = session.part
        val bore = session.named("bore").id
        session.change(before.updating(bore) { it.copy(definition = disc) })
        assertEquals(before, session.part, "a feature in it is not changed")
        assertEquals("boss 0's contents are locked", session.question()?.text)
        session.change(before.adding("more", disc, element = group).first)
        assertEquals(before, session.part, "nor is anything added in it")
        session.change(before.copy(features = before.features.filter { it.id != bore }))
        assertEquals(before, session.part, "nor taken out of it")
        session.change(before.copy(elements = before.elements.map { it.copy(location = listOf("5 mm", "0 mm", "0 mm")) }))
        assertEquals("5 mm", session.part.element(group).location.first(), "the group itself still moves")
        session.view.unlockOffer?.let(session::unlock)
        assertFalse(session.part.element(group).contentsLocked)
        session.undo()
        assertTrue(session.part.element(group).contentsLocked, "one undo step")
        val read = DocumentFormat.decode(DocumentFormat.encode(session.document))
        assertTrue(read.parts.single().elements.single().contentsLocked, "kept in the file")
        val old = DocumentFormat.decode(DocumentFormat.encode(boss().document).replace("version: 157", "version: 156"))
        assertFalse(old.parts.single().elements.single().contentsLocked, "off in a file from before it")
    }

    @Test
    fun aFaceSeveralGroupedVolumesMakeMovesWhole() {
        val session = grouped("plate" to wide, "block" to beside)
        val top = session.scene.faces.first {
            it.face.surface is Plane &&
                it.face.normalAt(it.face.edges.first().startVertex.position).z > 0.99
        }
        session.drag(top, 3.0)
        assertEquals(50.0 * 30.0 * 13.0, session.volume(), 1e-3)
        assertEquals(listOf("13 mm", "13 mm"), session.part.features.map { (it.definition as ExtrudeFeature).distance })
    }

    @Test
    fun aFaceOnlyTheGroupsJoinPartedMovesAsOne() {
        val slab = ExtrudeFeature(ProfileDefinition.Rectangle("80 mm", "10 mm"), "10 mm")
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "30 mm"), "30 mm", origin = listOf("35 mm", "-10 mm", "-10 mm"))
        val session = grouped("slab" to slab, "post" to post)
        val tops = session.scene.faces.filter { it.face.name.value.startsWith("${session.named("slab").id.value}.top") }
        assertEquals(2, tops.size, "the post parts the slab's top")
        session.drag(tops.first(), 2.0)
        assertEquals("12 mm", (session.named("slab").definition as ExtrudeFeature).distance)
        assertEquals(2, session.part.features.size, "nothing added")
    }

    @Test
    fun everyFlatFaceOfGroupedVolumesChangesWhatMadeIt() {
        val count = grouped("plate" to wide, "bar" to across).scene.faces.size
        val wrong = (0 until count).mapNotNull { index ->
            val session = grouped("plate" to wide, "bar" to across)
            val face = session.scene.faces[index]
            session.view.select(face)
            val dragged = session.dragPickedFace(1.0)
            "${face.face.name}: $dragged, ${session.part.features.map {
                it.name
            }}, ${session.evaluation.problems.map { it.said }}".takeUnless {
                dragged && session.part.features.size == 2 && session.evaluation.problems.isEmpty()
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aGroupedCodeVolumesFaceSetsItsNumber() {
        val (one, group) = Part().addingElement("boss 0")
        val source = "val width by param(40.mm)\nvolume(\"b\", box(width, 30.mm, 20.mm))\n"
        val session = Session(one.adding("code", CodeFeature(source), element = group).first, "code")
        session.drag(session.facing("code", Vec3.X), 3.0)
        assertTrue("param(43" in (session.named("code").definition as CodeFeature).source)
    }

    @Test
    fun aFilletBetweenGroupedVolumesGoesAfterTheGroupAndOneOfALockedGroupToo() {
        val session = grouped("plate" to wide, "bar" to across)
        val edge = { a: FaceKey, b: FaceKey -> EdgeReference(FaceReference(a.face.name.value), FaceReference(b.face.name.value)) }
        val joint = edge(session.facing("plate", Vec3.Z), session.facing("bar", Vec3.X * -1.0))
        session.add("between", BlendFeature(listOf(joint), "1 mm"))
        assertNull(session.named("between").element, "after the group")

        val alone = boss()
        alone.setContentsLocked(alone.boss(), true)
        val before = alone.part.features
        val rim = edge(alone.facing("disc", Vec3.Z), alone.wall())
        alone.add("rim", BlendFeature(listOf(rim), "1 mm"))
        assertEquals(before, alone.part.features.take(2))
        assertNull(alone.named("rim").element, "after the locked group")
        assertEquals(emptyList(), alone.evaluation.problems)
    }
}
