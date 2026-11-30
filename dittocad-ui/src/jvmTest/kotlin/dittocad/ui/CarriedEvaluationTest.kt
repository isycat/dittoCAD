package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.cornerAt
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An edit of some parts carries every other part's result on from the edit before, and what the window places and the
 * collision search boxes of them (PERF-28): what it shows is what evaluating the same document afresh shows.
 */
class CarriedEvaluationTest {
    private fun block(size: String, height: String) = ExtrudeFeature(ProfileDefinition.Rectangle(size, size), height)

    // Five blocks in a row, each placed half into the one before.
    private val document: Document = (2..PARTS).fold(
        Document().updatingPart(PartId("P1")) {
            it.adding("block", block("10 mm", "10 mm")).first
        },
    ) { made, i ->
        made.addingPart("Part $i").let { (next, id) -> next.updatingPart(id) { it.adding("block", block("10 mm", "10 mm")).first } }
    }.let { made ->
        Joining.placing(
            made,
            made.parts.drop(1).mapIndexed { k, part ->
                part.id to Transform.translation(Vec3(5.0 * (k + 1), 0.0, 0.0))
            }.toMap(),
        )
    }

    private fun opened(document: Document) = Session(document, "carried").also {
        it.view.enterPart(null)
        it.searchCollisions()
    }

    private fun Double.rounded() = round(this * ROUNDING) / ROUNDING

    /** What the session shows of its parts: each one's volumes' extents, where the window places them, the collisions and the frame. */
    private fun Session.shows(): List<Any?> = listOf(
        evaluated.parts.mapValues { (_, result) -> result.evaluation.bodies.values.map { it.bounds.toString() } },
        evaluated.placedAhead.mapValues { (_, placed) -> placed.at to placed.bodies.map { it.body.bounds.toString() } },
        collisions().map { Triple(it.a, it.b, it.volume.rounded()) },
        evaluated.framing?.second?.value.toString(),
        evaluated.parts.mapValues { (_, result) -> result.evaluation.datums.toString() },
    )

    private fun Session.editing(part: String, height: String) = changeDocument(
        document.updatingPart(PartId(part)) {
            it.updating(FeatureId("F1")) { feature -> feature.copy(definition = block("10 mm", height)) }
        },
    )

    @Test
    fun anEditOfSomePartsShowsWhatTheDocumentEvaluatedAfreshDoes() {
        val session = opened(document)
        listOf("P3" to "14 mm", "P3" to "9 mm", "P1" to "30 mm", "P5" to "2 mm", "P3" to "10 mm").forEach { (part, height) ->
            val evaluated = session.partsEvaluated
            session.editing(part, height)
            session.searchCollisions()
            assertEquals(evaluated + 1, session.partsEvaluated, "$part at $height: the part edited alone evaluated")
            val afresh = opened(session.document).shows()
            val shown = session.shows()
            afresh.indices.forEach {
                assertEquals(afresh[it], shown[it], "$part at $height, what is shown ${it + 1}: as the document evaluated afresh")
            }
        }
    }

    @Test
    fun anEditOfTwoPartsAtOnceShowsWhatTheDocumentEvaluatedAfreshDoes() {
        val session = opened(document)
        val evaluated = session.partsEvaluated
        session.changeDocument(
            session.document.updatingPart(PartId("P2")) {
                it.updating(FeatureId("F1")) { feature -> feature.copy(definition = block("10 mm", "20 mm")) }
            }
                .updatingPart(PartId("P4")) {
                    it.updating(FeatureId("F1")) { feature -> feature.copy(definition = block("4 mm", "10 mm")) }
                },
        )
        session.searchCollisions()
        assertEquals(evaluated + 2, session.partsEvaluated, "the two parts edited alone evaluated")
        assertEquals(opened(session.document).shows(), session.shows())
    }

    // The row, with a linked instance of the first block, a mirror image of the third and a marker whose point is held to
    // a corner of the fifth.
    private val linked: Document = document.let { row ->
        val (withCopy, copy) = row.addingPart("Copy")
        val (withImage, image) = withCopy.addingPart("Image")
        val (withMarker, marker) = withImage.addingPart("Marker")
        val pointed = withMarker
            .updatingPart(copy) { it.copy(link = PartLink(PartId("P1"))) }
            .updatingPart(image) { it.copy(link = PartLink(PartId("P3"), mirrored = true)) }
            .updatingPart(marker) { it.adding("point", ConstructionFeature(Datum.Point())).first }
            // Written where the link holds it, as the window writes it: the fifth block's corner, from where the marker stands.
            .updatingPart(marker) { it.updating(FeatureId("F1")) { point -> point.copy(location = listOf("-30 mm", "10 mm", "10 mm")) } }
        val bodies = Session(pointed, "row").resultOf(PartId("P5")).evaluation.bodies
        val corner = bodies.values.single().bounds.max
        val point = pointed.part(marker).features.single().id
        val placed = Joining.placing(
            pointed,
            mapOf(
                copy to Transform.translation(Vec3(0.0, 40.0, 0.0)),
                image to Transform.translation(Vec3(0.0, -40.0, 0.0)),
                marker to Transform.translation(Vec3(60.0, 0.0, 0.0)),
            ),
        )
        placed.copy(
            snapLinks = listOf(
                SnapLink(
                    SnappedHandle(marker, HandleOwner.Feature(point), HandleNames.LOCATION),
                    checkNotNull(cornerAt(PartId("P5"), bodies.keys.single(), corner, bodies)),
                ),
            ),
        )
    }

    @Test
    fun anEditCarriesOnThroughLinkedInstancesMirrorImagesAndLinksBetweenParts() {
        val session = opened(linked)
        // The part edited, and the parts evaluated for it: a linked instance is its source's evaluation; a mirror image
        // and a part whose link reads the part edited are evaluated again.
        val image = linked.parts[PARTS + 1].id
        val marker = linked.parts[PARTS + 2].id
        val copy = linked.parts[PARTS].id
        listOf(
            "P1" to setOf(PartId("P1"), copy),
            "P3" to setOf(PartId("P3"), image),
            "P5" to setOf(PartId("P5"), marker),
            "P2" to setOf(PartId("P2")),
        ).forEachIndexed { k, (part, reached) ->
            val before = session.evaluated
            val evaluated = session.partsEvaluated
            session.editing(part, "${12 + k} mm")
            session.searchCollisions()
            assertEquals(reached, session.evaluated.partsChangedSince(before), "$part edited: the parts it reaches alone gone through")
            val evaluates = reached.count { it != copy }
            assertEquals(evaluated + evaluates, session.partsEvaluated, "$part edited: the parts it reaches alone evaluated")
            val afresh = opened(session.document).shows()
            val shown = session.shows()
            afresh.indices.forEach {
                assertEquals(afresh[it], shown[it], "$part edited, what is shown ${it + 1}: as the document evaluated afresh")
            }
        }
    }

    /** The top face of the block of [part], entered to edit, picked. */
    private fun Session.topPicked(part: PartId) {
        view.enterPart(part)
        val top = scene.faces.filter { face ->
            face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > NORMAL_UP
        }.maxBy { face -> face.face.edges.first().startVertex.position.z }
        view.select(Selection.Faces(listOf(top)))
    }

    /**
     * A face dragged by its handle carries every part linked to it along at each step, as an edit typed does (owner,
     * 2026-11-26: a dragged face once left what is linked to it behind): a linked instance, a mirror image, and a point
     * held to a corner in another part all stand where the document evaluated afresh puts them, step by step and at the end.
     */
    @Test
    fun aFaceDraggedCarriesEveryPartLinkedToItAlongAtEachStep() {
        listOf(PartId("P1"), PartId("P3"), PartId("P5")).forEach { part ->
            val session = opened(linked)
            session.topPicked(part)
            val handle = checkNotNull(handlesShown(session)).second.single()
            session.beginGesture()
            DRAGS.forEach { to ->
                session.dragTo(handlesShown(session)?.first, checkNotNull(handle.drag(to)))
                // The collisions found before a drag are kept through it, and found again as it ends.
                assertShownAsAfresh(session, "$part's top dragged $to mm", collisions = false)
            }
            session.endGesture()
            session.searchCollisions()
            assertShownAsAfresh(session, "$part's top dragged and let go", collisions = true)
        }
    }

    // Each part's volumes and points as the document evaluated afresh makes them, and the collisions where [collisions]: where
    // the window places the parts and frames them depends on the part being edited, which a session opened afresh is not in.
    private fun assertShownAsAfresh(session: Session, what: String, collisions: Boolean) {
        val afresh = opened(session.document).shows()
        val shown = session.shows()
        (listOf(RESULTS, DATUMS) + listOfNotNull(COLLISIONS.takeIf { collisions })).forEach {
            assertEquals(afresh[it], shown[it], "$what, what is shown ${it + 1}: as the document evaluated afresh")
        }
    }

    private companion object {
        const val PARTS = 5
        const val ROUNDING = 1e6

        // How far up a face's normal points for it to count as a top.
        const val NORMAL_UP = 0.99

        // Where among what [shows] lists stand each part's volumes, the collisions and each part's points.
        const val RESULTS = 0
        const val COLLISIONS = 2
        const val DATUMS = 4
        val DRAGS = listOf(2.0, 5.0, 3.0)
    }
}
