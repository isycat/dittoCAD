package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Change isolation in the window (window intake): what an edit shows of the volumes it left as they were is carried on
 * from the result before it, and only the volumes after them are meshed and painted. What it shows is what a session
 * opened on the edited document shows.
 */
class EditedVolumesShownTest {
    private fun block(height: String, at: Int) = ExtrudeFeature(
        ProfileDefinition.Rectangle("20 mm", "20 mm"),
        height,
        origin = listOf("${(at % ROW) * 30} mm", "${(at / ROW) * 30} mm", "0 mm"),
    )

    private fun blocks(count: Int): Document =
        Document.of((0 until count).fold(Part()) { part, i -> part.adding("block ${i + 1}", block("10 mm", i)).first })

    private fun Document.height(feature: FeatureId, height: String): Document = updatingPart(parts.single().id) { part ->
        part.updating(feature) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }
    }

    /** What [session] shows of its one part: each volume as drawn, in order, with its faces, box and colour. */
    private fun shown(session: Session): List<String> {
        val result = session.resultOf(session.document.parts.single().id)
        val scene = result.scene
        val drawn = scene.bodies.mapIndexed { at, body ->
            val faces = scene.facesOf(body.id).map { it.face.name.value }
            "$at ${body.id} ${body.body.properties.volume} ${body.mesh.faces.size} ${body.color} ${scene.body(body.id) === body} $faces"
        }
        val ids = scene.faces.indices.map { scene.keyOf(it + 1)?.let { key -> "${key.body}/${key.face.name.value}" } }
        return drawn + listOf("${result.bounds}", "${result.atRest}", "${result.evaluation.problems}", "${scene.faceCount}") +
            ids.map { "$it" }
    }

    @Test
    fun anEditOfALaterVolumeShowsWhatASessionOpenedOnItShows() {
        val session = Session(blocks(COUNT), "carried")
        session.view.enterPart(null)
        val last = FeatureId("F$COUNT")
        listOf("11 mm", "12 mm", "13 mm", "12 mm").forEach { height ->
            session.changeDocument(session.document.height(last, height))
            assertEquals(shown(Session(session.document, "fresh")), shown(session), "the last block $height high")
        }
    }

    @Test
    fun anEditCarriesOnTheMeshesOfTheVolumesItLeftAsTheyWere() {
        val session = Session(blocks(COUNT), "carried")
        session.view.enterPart(null)
        val last = FeatureId("F$COUNT")
        val first = session.resultOf(session.document.parts.single().id).scene.bodies.first()
        listOf("11 mm", "12 mm", "13 mm").forEach { height -> session.changeDocument(session.document.height(last, height)) }
        val now = session.resultOf(session.document.parts.single().id).scene.bodies.first()
        assertSame(first.mesh, now.mesh, "the first block's mesh carried on")
    }

    @Test
    fun anEditOfTheFirstVolumeShowsWhatASessionOpenedOnItShows() {
        val session = Session(blocks(COUNT), "carried")
        session.view.enterPart(null)
        val first = FeatureId("F1")
        listOf("11 mm", "12 mm", "13 mm", "12 mm").forEach { height ->
            session.changeDocument(session.document.height(first, height))
            assertEquals(shown(Session(session.document, "fresh")), shown(session), "the first block $height high")
        }
        val last = session.resultOf(session.document.parts.single().id).scene.bodies.last()
        session.changeDocument(session.document.height(first, "14 mm"))
        assertSame(last, session.resultOf(session.document.parts.single().id).scene.bodies.last(), "the last block drawn as it was")
    }

    /** The first block made round and back: it draws other faces than it did in its place, and shows as when opened. */
    @Test
    fun aVolumeMadeAnewWithOtherFacesInItsPlaceShowsWhatASessionOpenedOnItShows() {
        val session = Session(blocks(COUNT), "carried")
        session.view.enterPart(null)
        val first = FeatureId("F1")
        listOf<ProfileDefinition>(
            ProfileDefinition.Circle("8 mm"),
            ProfileDefinition.Circle("9 mm"),
            ProfileDefinition.Rectangle("20 mm", "20 mm"),
        )
            .forEach { profile ->
                session.changeDocument(
                    session.document.updatingPart(session.document.parts.single().id) { part ->
                        part.updating(first) { it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = profile)) }
                    },
                )
                assertEquals(shown(Session(session.document, "fresh")), shown(session), "the first block made $profile")
            }
    }

    /** Random edits, most of them again of the block edited last: each shows what a session opened on it shows. */
    @Test
    fun anyRunOfEditsShowsWhatASessionOpenedOnItShows() {
        val random = Random(SEED)
        val session = Session(blocks(COUNT), "carried")
        session.view.enterPart(null)
        var edited = FeatureId("F$COUNT")
        repeat(EDITS) {
            if (random.nextInt(3) == 0) edited = FeatureId("F${1 + random.nextInt(COUNT)}")
            session.changeDocument(session.document.height(edited, "${4 + random.nextInt(8)} mm"))
            assertEquals(shown(Session(session.document, "fresh")), shown(session), "after editing $edited")
        }
    }

    private companion object {
        const val COUNT = 12
        const val ROW = 4
        const val SEED = 7
        const val EDITS = 16
    }
}
