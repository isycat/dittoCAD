package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Cutting
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.linkingSnap
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.linkedPlace
import dittocad.model.evaluation.pickedGeometry
import dittocad.model.evaluation.solvedAs
import dittocad.model.evaluation.standingIn
import dittocad.model.evaluation.ties
import kotlin.test.assertNotNull

internal fun Part.placing(
    name: String,
    pick: ConstructionPick,
    element: ElementId? = null,
    scope: Transform = Transform.IDENTITY,
): Pair<Part, FeatureId> {
    val standing = assertNotNull(pick.standingIn(scope))
    val (part, id) = adding(name, ConstructionFeature(standing.datum), element = element)
    return part.updating(id) { it.copy(location = standing.location, rotation = standing.rotation) } to id
}

internal fun Part.constructing(pick: ConstructionPick, cutting: Cutting? = null): Document {
    val made = Evaluator().evaluate(this)
    val geometry = pickedGeometry(pick) ?: assertNotNull(linkedPlace(pick, made.solids, made.parameters.inScope))
    val standing = assertNotNull(pick.standingIn(Transform.IDENTITY, geometry))
    val (part, feature) = adding("construction", ConstructionFeature(standing.datum, cutting))
    val placed = part.updating(feature) { it.copy(location = standing.location, rotation = standing.rotation) }
    return assertNotNull(pick.ties(id, geometry, made.solids)).map {
        it.holding(id, feature)
    }.fold(Document.of(placed), Document::linkingSnap)
}

internal fun Document.evaluated() = Evaluator().evaluate(this, parts.single().id)

internal fun Document.detached(): Document {
    val evaluation = evaluated()
    val solved = updatingPart(parts.single().id) { it.solvedAs(evaluation) }
    return snapLinks.fold(solved, Document::unlinkingSnap)
}
