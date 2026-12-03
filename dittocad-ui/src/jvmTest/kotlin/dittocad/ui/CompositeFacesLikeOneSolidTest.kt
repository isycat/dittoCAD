package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A composite is one solid in every respect (owner, 2026-11-20): whatever is made after it, a round hole, a square
 * pocket, a boss, a slot, its faces drag exactly as they do on one plain block of the same shape, through the one path
 * every face takes: the feature that made a face sizes it, and only a face no feature sizes moves as an extension or a
 * cut. Every flat face the composite's pieces made moves either way, as far as a plain block's would.
 */
class CompositeFacesLikeOneSolidTest {
    private val left = ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")
    private val right = ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm"))
    private val plain = ExtrudeFeature(ProfileDefinition.Rectangle("110 mm", "40 mm"), "20 mm")

    /** What is made after the solid, through or onto where the two pieces meet, by kind. */
    private val after: Map<String, FeatureDefinition> = mapOf(
        "round hole" to
            ExtrudeFeature(
                ProfileDefinition.Circle("6 mm"),
                "-40 mm",
                origin = listOf("55 mm", "20 mm", "30 mm"),
                operation = Operation.Cut(),
            ),
        "square pocket" to
            ExtrudeFeature(
                ProfileDefinition.Rectangle("12 mm", "10 mm"),
                "-8 mm",
                origin = listOf("50 mm", "15 mm", "20 mm"),
                operation = Operation.Cut(),
            ),
        "boss" to
            ExtrudeFeature(
                ProfileDefinition.Circle("5 mm"),
                "6 mm",
                origin = listOf("55 mm", "20 mm", "20 mm"),
                operation = Operation.Add(),
            ),
    )

    /** The two pieces grouped, Combine children on, then [kind] after them; or one plain block and [kind] where not [composite]. */
    private fun session(kind: String, composite: Boolean): Session {
        val part = if (composite) Part().adding("left", left).first.adding("right", right).first else Part().adding("block", plain).first
        val session = Session(Document.of(part), kind)
        if (composite) {
            session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
            session.group()
        }
        session.change(session.part.adding(kind, after.getValue(kind)).first)
        return session
    }

    @Test
    fun aFeaturesFacesAfterACompositeAreItsOwnToSizeAsOnOnePlainBlock() {
        val wrong = after.keys.flatMap { kind ->
            val made = session(kind, composite = true)
            val feature = made.part.features.single { it.name == kind }.id
            val faces = made.scene.faces.filter { makerOf(it) == feature }
            assertTrue(faces.isNotEmpty(), "$kind made faces")
            faces.mapNotNull { face ->
                made.view.select(face)
                val shown = handlesShown(made)
                val plainSession = session(kind, composite = false)
                // The same face of the same feature: named after it, the feature's id aside.
                val plainFeature = plainSession.part.features.single { it.name == kind }.id
                val suffix = face.face.name.value.substringAfter('.')
                val twin = plainSession.scene.faces.first {
                    makerOf(it) == plainFeature && it.face.name.value.substringAfter('.') == suffix
                }
                plainSession.view.select(twin)
                val plainShown = handlesShown(plainSession)
                val owner = shown?.first?.let { made.part.feature(it).name }
                val plainOwner = plainShown?.first?.let { plainSession.part.feature(it).name }
                "$kind ${face.face.name}: sized by $owner, on a plain block by $plainOwner".takeUnless {
                    owner == plainOwner && owner == kind && shown?.second?.size == plainShown?.second?.size
                }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun draggingAFeaturesFaceAfterACompositeChangesThatFeatureAlone() {
        after.keys.forEach { kind ->
            val session = session(kind, composite = true)
            val feature = session.part.features.single { it.name == kind }
            // Its side: the face its size moves, round or flat.
            val face = session.scene.faces.filter { makerOf(it) == feature.id }.first { face ->
                session.view.select(face)
                handlesShown(session)?.second?.size == 1
            }
            session.view.select(face)
            assertTrue(session.dragPickedFace(1.0), "$kind: its face drags")
            assertTrue(session.part.features.none { it.definition is FaceMoveFeature }, "$kind: no extension or cut made of its face")
            assertTrue(session.part.feature(feature.id).definition != feature.definition, "$kind: its own size changed")
        }
    }

    @Test
    fun everyFlatFaceThePiecesMadeMovesEitherWayAndDrags() {
        val session = session("round hole", composite = true)
        val hole = session.part.features.single { it.name == "round hole" }.id
        val pieces = session.scene.faces.filter { it.face.surface is Plane && makerOf(it) != hole }
        val stuck = pieces.mapNotNull { face ->
            val name = face.face.name
            // How far the face's arrow lets it go: from the solid a new move of it applies to, after the composite.
            val before = session.view.beforeMoves.of(
                session.evaluation,
                session.part,
                BeforeMoves.Asked(name, BodyId(face.body), null, session.faceMoveLevel(name)),
            )
            val reach = Shells.moveRange(before ?: session.view.shown.body(face.body)!!.body, name)
            "$name reaches only $reach".takeUnless { reach.start < -1.0 && reach.endInclusive > 1.0 }
        }
        assertTrue(stuck.isEmpty(), stuck.joinToString("\n"))
        val unmoved = pieces.indices.mapNotNull { index ->
            val fresh = session("round hole", composite = true)
            val face = fresh.scene.faces.filter { it.face.surface is Plane && makerOf(it) != hole }[index]
            val volume = fresh.evaluation.solids.values.sumOf { MassProperties.of(it).volume }
            fresh.view.select(face)
            fresh.dragPickedFace(2.0)
            val now = fresh.evaluation.solids.values.sumOf { MassProperties.of(it).volume }
            "${face.face.name}: ${fresh.evaluation.problems.map { it.said }}".takeIf {
                fresh.evaluation.problems.isNotEmpty() || abs(now - volume) < 1.0
            }
        }
        assertEquals(emptyList(), unmoved)
    }
}
