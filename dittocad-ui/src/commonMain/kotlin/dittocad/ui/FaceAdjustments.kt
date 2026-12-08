package dittocad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dittocad.code.units.Dimension
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import dittocad.model.document.holding
import dittocad.model.document.locatingIn
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.Names

/**
 * The adjustments of faces [holders] hold, each a rotation or a location of a face, attributes of what the holder
 * makes or of the extension or cut it is: those of the faces [shows] takes, under one heading, each a card of its own,
 * headed by what it is and a link to its face (report 672).
 */
@Composable
internal fun FaceAdjustments(session: Session, holders: List<Feature>, shows: (FaceReference, BodyId?) -> Boolean) {
    val any = holders.any { holder ->
        holder.rotationsHeld.any { shows(it.face, it.body) } || holder.locationsHeld.any { shows(it.face, it.body) }
    }
    if (!any) return
    Heading(FACE_ADJUSTMENTS)
    holders.forEach { FaceAdjustmentItems(session, it, shows) }
}

/**
 * The adjustments [holder] holds of the faces [shows] takes: for a rotation, the axis it rotates about, an edge or
 * round face's axis it was picked about, X, Y or Z through a point, or a construction line of the part, and how far;
 * for a location, where the face stands.
 */
@Composable
private fun FaceAdjustmentItems(session: Session, holder: Feature, shows: (FaceReference, BodyId?) -> Boolean) {
    holder.rotationsHeld.forEachIndexed { index, rotation ->
        if (!shows(rotation.face, rotation.body)) return@forEachIndexed
        val set = { changed: FaceRotation ->
            session.update(holder.id) { it.holding(it.rotationsHeld.mapIndexed { at, old -> if (at == index) changed else old }) }
        }
        // Each an item of its own: deleted, its face stands unrotated (report 664).
        val deleted = { session.update(holder.id) { it.holding(it.rotationsHeld.filterIndexed { at, _ -> at != index }) } }
        InspectorItem(ROTATION_OF, deleted, faceLink(session, rotation.face, rotation.body)) {
            FaceRotationEditor(session, holder.id, rotation, set)
        }
    }
    holder.locationsHeld.forEachIndexed { index, location ->
        if (!shows(location.face, location.body)) return@forEachIndexed
        val placed = { next: List<FaceLocation> -> session.change(session.part.locatingIn(holder.id, next)) }
        // Deleted, its face stands where what made it put it.
        InspectorItem(LOCATION_OF, { placed(holder.locationsHeld - location) }, faceLink(session, location.face, location.body)) {
            XyzField(
                Language.spoken.location(),
                location.location,
                expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH),
            ) {
                    axis,
                    written,
                ->
                val moved = location.copy(location = location.location.mapIndexed { at, old -> if (at == axis) written else old })
                placed(holder.locationsHeld.mapIndexed { at, old -> if (at == index) moved else old })
            }
        }
    }
}

/** [face] by its name, a link that picks it on the model, as every name of a thing in the inspector is. */
private fun faceLink(session: Session, face: FaceReference, body: BodyId?): @Composable () -> Unit = {
    val words = Names.ofFace(session.part, face.value, session.evaluation)
    val key = watched(session, face, body) { session.faceKeyOf(face, body) }
    if (key == null) {
        Text(words, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    } else {
        PickLink(session, Selection.Faces(listOf(key)), words, ITEM_LINK)
    }
}

/**
 * An edge by the two faces it runs between, as "Edge between F2 bottom and F5 side of \"Shell\"": what they are
 * both of said once, so two edges of one face read apart.
 */
internal fun edgeName(first: String, second: String): String {
    val of = first.indexOf(OF_QUOTED).takeIf { it >= 0 }?.let { first.substring(it) }
    val one = if (of != null && second.endsWith(of)) first.removeSuffix(of) else first
    return Language.spoken.edgeBetweenAnd(one, second)
}

private const val OF_QUOTED = " of \""

/** What the list of a volume's face adjustments, each a location or a rotation of one of its faces, is headed. */
val FACE_ADJUSTMENTS: String get() = Language.spoken.faceAdjustments()

// What each face adjustment's card is headed, before the link to its face.
internal val ROTATION_OF: String get() = Language.spoken.rotationOf()
internal val LOCATION_OF: String get() = Language.spoken.locationOf()

@Composable
private fun FaceRotationEditor(session: Session, holder: FeatureId, rotation: FaceRotation, set: (FaceRotation) -> Unit) {
    val scope = parametersInScope(session)
    val principal = Axis.entries.map { axis ->
        (rotation.about as? RotationAxis.Principal)?.takeIf { it.axis == axis } ?: RotationAxis.Principal(axis)
    }
    val lines = session.part.features.filter { (it.definition as? ConstructionFeature)?.datum is Datum.Line }
        .map { RotationAxis.Construction(it.id) }
    val axes = (listOf(rotation.about) + principal + lines).distinct()
    // Any axis input takes a round face's axis (docs/ux-standards.md §1, report 521), in the one field (report 672).
    val picking = session.pickingOnModel(holder, OnModel.ROUND_FACE)
    val pick = PickOnModel(OnModel.ROUND_FACE.pick, OnModel.ROUND_FACE.waiting, picking) { session.pickOnModel(holder, OnModel.ROUND_FACE) }
    SelectField(Language.spoken.about(), axes, rotation.about, { turnAxisName(session, it) }, pick) { set(rotation.copy(about = it)) }
    (rotation.about as? RotationAxis.Principal)?.let { through ->
        XyzField(Language.spoken.through(), through.origin, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
            set(rotation.copy(about = through.copy(origin = through.origin.mapIndexed { at, old -> if (at == index) written else old })))
        }
    }
    NumberField(Language.spoken.angle(), rotation.angle, expressionCheck(scope, Dimension.ANGLE), { set(rotation.copy(angle = it)) })
}

/** What [axis] is called in the inspector: the edge or the axis it was made about, X, Y or Z, or its construction line's name. */
internal fun turnAxisName(session: Session, axis: RotationAxis): String = when (axis) {
    is RotationAxis.Edge -> edgeName(
        Names.ofFace(session.part, axis.edge.first.value, session.evaluation),
        Names.ofFace(session.part, axis.edge.second.value, session.evaluation),
    )
    is RotationAxis.OfFace -> Language.spoken.axisOf(Names.ofFace(session.part, axis.face.value, session.evaluation))
    is RotationAxis.Principal -> axis.axis.name
    is RotationAxis.Construction -> session.part.featureOrNull(axis.feature)?.name ?: axis.feature.value
    is RotationAxis.Fixed -> Language.spoken.fixedLine()
    is RotationAxis.OwnAxis -> "Own axis ${if (axis.which == 0) "U" else "V"} of ${Names.ofFace(
        session.part,
        axis.face.value,
        session.evaluation,
    )}"
}
