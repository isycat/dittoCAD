package dittocad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.components.SquareButton
import dittocad.code.units.Dimension
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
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
            FaceRotationEditor(session, holder.id, index, rotation, set)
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

/**
 * A face rotation's Axis, a reference picked on the model as any selection box takes one: a click on the field waits for
 * a straight edge, a round face (its axis) or a construction line clicked; X, Y and Z, which have no place to click on
 * the model, are buttons under its label, with the point they run through on the row after. Then the angle.
 */
@Composable
private fun FaceRotationEditor(session: Session, holder: FeatureId, index: Int, rotation: FaceRotation, set: (FaceRotation) -> Unit) {
    val scope = parametersInScope(session)
    val view = session.view
    val picking = view.pickingFace == holder && view.pickingAxisOf == index
    val pick = PickOnModel(PICK_AXIS_LINE, PICK_AXIS_LINE, picking) {
        if (picking) {
            view.pickingFace = null
        } else {
            view.pickingFace = holder
            view.pickingAxisOf = index
        }
    }
    val principal = rotation.about as? RotationAxis.Principal
    PickField(Language.spoken.axis(), turnAxisName(session, rotation.about), pick) {
        Axis.entries.forEach { axis ->
            val chosen = {
                if (picking) view.pickingFace = null
                set(rotation.copy(about = principal?.copy(axis = axis) ?: RotationAxis.Principal(axis)))
            }
            val tagged = Modifier.testTag("$AXIS_BUTTON:${axis.name}")
            SquareButton(axis.name, tagged, selected = principal?.axis == axis, onClick = chosen) { tint ->
                Text(axis.name, style = MaterialTheme.typography.labelLarge, color = tint)
            }
        }
    }
    principal?.let { through ->
        XyzField(Language.spoken.through(), through.origin, expressionCheck(scope, Dimension.LENGTH)) { at, written ->
            set(rotation.copy(about = through.copy(origin = through.origin.mapIndexed { place, old -> if (place == at) written else old })))
        }
    }
    NumberField(Language.spoken.angle(), rotation.angle, expressionCheck(scope, Dimension.ANGLE), { set(rotation.copy(angle = it)) })
}

/** Marks a face rotation's X, Y and Z buttons, by the axis. */
const val AXIS_BUTTON = "axis-button"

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
