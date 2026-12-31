package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.pressingOrPulling
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The elements panel keeps the hierarchy coherent as rows are added: a new row stands right after
 * what it builds on, never with rows it has nothing to do with between them, while a row that acts on another still
 * comes after it.
 */
class CoherentRowsTest {
    private fun block(x: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm", origin = listOf(x, "0 mm", "0 mm"))

    private fun Session.names() = listed(null).map { row -> part.feature((row as Selection.Feature).id).name }

    private fun Session.pullSideOf(name: String) {
        val maker = part.features.single { it.name == name }.id
        // Its size left as it is: an extension of it.
        val side = scene.faces.first { makerOf(it) == maker && it.face.name.value.endsWith(".side3") }
        change(part.pressingOrPulling(side.face.name, "5 mm").first)
    }

    @Test
    fun anExtensionStandsRightAfterTheBlockItExtends() {
        val part = Part().adding("plate", block("0 mm")).first.adding("plate 2", block("100 mm")).first
        val session = Session(Document.of(part), "rows")
        session.pullSideOf("plate")
        assertEquals(listOf("plate", "extension", "plate 2"), session.names())
    }

    @Test
    fun aCutOfTwoBlocksStillComesAfterBoth() {
        val part = Part().adding("plate", block("0 mm")).first.adding("plate 2", block("30 mm")).first
            .adding(
                "hole",
                ExtrudeFeature(
                    ProfileDefinition.Circle("4 mm"),
                    "-40 mm",
                    origin = listOf("35 mm", "15 mm", "30 mm"),
                    operation = Operation.Cut(),
                ),
            )
            .first
        val session = Session(Document.of(part), "rows")
        session.pullSideOf("plate")
        val names = session.names()
        assertEquals("extension", names[names.indexOf("plate") + 1], "the extension right after its block: $names")
        assertEquals("hole", names.last(), "the hole cuts both, after both: $names")
    }

    @Test
    fun aNewSketchOnAPlaneGoesLastNeverToTheTop() {
        val part = Part().adding("plate", block("0 mm")).first.adding("plate 2", block("100 mm")).first
        val session = Session(Document.of(part), "rows")
        session.newSketch()
        assertEquals(listOf("plate", "plate 2", "sketch"), session.names())
    }

    @Test
    fun aNewSketchOnAFaceStandsRightAfterTheBlockItIsDrawnOn() {
        val part = Part().adding("plate", block("0 mm")).first.adding("plate 2", block("100 mm")).first
        val session = Session(Document.of(part), "rows")
        val maker = session.part.features.single { it.name == "plate" }.id
        val top = session.scene.faces.first { makerOf(it) == maker && it.face.name.value.endsWith(".top") }
        session.newSketch(faceLink = linkTo(BodyId(top.body), top.face.name))
        assertEquals(listOf("plate", "sketch", "plate 2"), session.names())
    }

    @Test
    fun withTheSettingOnARowThatBuildsOnNothingGoesToTheTop() {
        val part = Part().adding("plate", block("0 mm")).first.adding("plate 2", block("100 mm")).first
        val session = Session(Document.of(part), "rows")
        session.newSketch()
        assertEquals(listOf("plate", "plate 2", "sketch"), session.names(), "off at first")
        Modelling(RunPreferences()).apply { freeRowsFirst(true, listOf(session)) }
        assertEquals(listOf("sketch", "plate", "plate 2"), session.names(), "on: at the top")
    }
}
