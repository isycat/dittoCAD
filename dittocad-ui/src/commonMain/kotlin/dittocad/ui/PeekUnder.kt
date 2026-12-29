@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.nearestOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/**
 * What [feature], an operation, acts on, seen under it in its edit context (report 648): the bodies it changed as they
 * stood before it, and every other body as the part has it; what it made from nothing is left out.
 */
internal fun Session.PartResult.underOperation(feature: FeatureId, drawn: (BodyId, Volume) -> SceneBody): Scene {
    val own = evaluation.featureBodies[feature].orEmpty()
    val earlier = evaluation.order.takeWhile { it != feature }.asReversed()
    val before = own.keys.mapNotNull { id ->
        earlier.firstNotNullOfOrNull { evaluation.featureBodies[it]?.get(id) }?.let { volume -> drawn(id, volume) }
    }
    return Scene(before + scene.bodies.filter { BodyId(it.id) !in own })
}

/** The edges of [pickables] the tool open acts on, while the view looks under it (report 648); none otherwise. */
fun Session.underToolEdges(pickables: Pickables): List<EdgeKey> {
    val feature = view.operation?.takeIf { view.peeksUnder } ?: return emptyList()
    val named = (definitionOf(feature) as? BlendFeature)?.edgesNamed.orEmpty()
    val bodies = evaluation.featureBodies[feature].orEmpty().keys
    return named.filter { it.first != it.second }.flatMap { reference ->
        val faces = setOf(FaceName(reference.first.value), FaceName(reference.second.value))
        bodies.flatMap { body -> nearestOf(pickables.edgesOf(body.value, faces), reference) { it.edge } }
    }.distinct()
}
