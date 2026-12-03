package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.LocationsFolded
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.UNSCALED
import dittocad.model.document.UNTURNED
import kotlinx.serialization.json.Json

/**
 * What an older file left to finish once it is read as a document ([dittocad.model.document.LocationsFolded]): each
 * volume that was turned about a line on the model stands turned as it stood, its location and rotation written in
 * numbers where that line lay as the part was made; and each part's origin, which carried every instance of it, is
 * folded into the place of each, so every instance stands where it stood and from then on stands on its own.
 */
internal object LocationsResolved {
    fun of(document: Document, turns: List<LocationsFolded.Turn>, partOrigins: Map<Int, List<String>>): Document {
        val turned = turns.groupBy { it.part }.entries.fold(document) { at, (index, inPart) ->
            val part = at.parts.getOrNull(index) ?: return@fold at
            at.updatingPart(part.id) { turning(at, it, inPart) }
        }
        return partOrigins.entries.fold(turned) { at, (index, origin) -> at.parts.getOrNull(index)?.let { carrying(at, it, origin) } ?: at }
    }

    /** [part] with each of [turns] written as its feature's location and rotation, found where the part's volumes stood as made. */
    private fun turning(document: Document, part: Part, turns: List<LocationsFolded.Turn>): Part {
        val unmoved = part.copy(features = part.features.map(::unmoved))
        val made = Evaluator().evaluate(document.updatingPart(part.id) { unmoved }, part.id)
        val values = made.parameters.inScope
        return turns.fold(part) { at, turn ->
            val feature = at.featureOrNull(turn.feature) ?: return@fold at
            val frame = made.frameOf(feature.element)
            val about = decoder.decodeFromJsonElement(RotationAxis.serializer(), turn.about)
            val line = lineOf(about, made)?.let { Line(frame.inverse().point(it.origin), frame.inverse().direction(it.direction)) }
            val angle = evaluateExpression(turn.angle, values).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value
            val by = Locating.vectorOf(turn.by, Dimension.LENGTH, values)
            val pivot = Locating.vectorOf(turn.pivot, Dimension.LENGTH, values)
            // A line no longer there, or an angle that reads nothing, leaves the volume carried but unturned.
            val rotation = if (line == null || angle == null) Transform.IDENTITY else Transform.rotation(line.direction, angle, line.origin)
            at.updating(feature.id) {
                it.copy(
                    location = Locating.lengthsWritten(by + rotation.point(pivot)),
                    rotation = Locating.anglesWritten(Locating.rotationOf(rotation)),
                )
            }
        }
    }

    private fun unmoved(feature: Feature) =
        feature.copy(location = feature.origin, rotation = UNTURNED, scale = UNSCALED, mirroredIn = null)

    private fun lineOf(about: RotationAxis, made: Evaluation): Line? = when (about) {
        is RotationAxis.Edge -> standingLine(made) { lineOfEdge(about.edge, it) }
        is RotationAxis.OfFace -> standingLine(made) { axisOfFace(about.face, it) }
        is RotationAxis.OwnAxis -> standingLine(made) { ownAxisOf(about, it) }
        is RotationAxis.Construction -> (made.datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) }
        is RotationAxis.Principal, is RotationAxis.Fixed -> null
    }

    /** The first line [find] reads off a volume of [made] where its solid stands, carried into the part. */
    private fun standingLine(made: Evaluation, find: (Map<BodyId, Body>) -> Line?): Line? =
        made.bodies.entries.firstNotNullOfOrNull { (id, volume) ->
            find(mapOf(id to volume.solid))?.let { line ->
                Line(volume.point(line.origin), volume.direction(line.direction))
            }
        }

    /**
     * [document] with [part]'s [origin], which carried what it makes, folded into the place of every part made as it is:
     * an instance's place after the carry, a mirror image's after the carry reflected, so each stands where it stood.
     */
    private fun carrying(document: Document, part: Part, origin: List<String>): Document {
        val values = Evaluator().evaluate(document, part.id).parameters.inScope
        val carry = Transform.translation(Locating.vectorOf(origin, Dimension.LENGTH, values))
        val made = document.parts.filter { document.sourceOf(it.id) == part.id }
        return Joining.placing(
            document,
            made.associate { held ->
                val reflected = if (document.isMirrorImage(held.id)) MIRROR_IMAGE after carry after MIRROR_IMAGE else carry
                held.id to (Joining.placementOf(document, held.id) after reflected)
            },
        )
    }

    private val decoder = Json { classDiscriminator = "kind" }
}
