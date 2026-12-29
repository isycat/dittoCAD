package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.FieldButton
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ReferenceField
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
 * makes or of the extension or cut it is: those of the faces [shows] takes, each a piece of one list, named by what it
 * is with a link to its face (report 672); [after] stands under them.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.FaceAdjustments(
    session: Session,
    holders: List<Feature>,
    shows: (FaceReference, BodyId?) -> Boolean,
    after: @Composable ColumnScope.() -> Unit = {},
) {
    val pieces = holders.flatMap { adjustmentsOf(session, it, shows) }
    if (pieces.isEmpty()) return
    InspectorSection(Panel.FACE_ADJUSTMENTS, FACE_ADJUSTMENTS) {
        Pieces(pieces)
        after()
    }
}

/**
 * The adjustments [holder] holds of the faces [shows] takes: for a rotation, the axis it rotates about, an edge or
 * round face's axis it was picked about, X, Y or Z through a point, or a construction line of the part, and how far;
 * for a location, where the face stands.
 */
private fun adjustmentsOf(
    session: Session,
    holder: Feature,
    shows: (FaceReference, BodyId?) -> Boolean,
): List<@Composable ColumnScope.() -> Unit> {
    val rotations = holder.rotationsHeld.withIndex().filter { (_, rotation) -> shows(rotation.face, rotation.body) }
    val locations = holder.locationsHeld.withIndex().filter { (_, location) -> shows(location.face, location.body) }
    return rotations.map { (index, rotation) ->
        val held: ((List<FaceRotation>) -> List<FaceRotation>) -> Unit = { change ->
            session.update(holder.id) { it.holding(change(it.rotationsHeld)) }
        }
        val piece: @Composable ColumnScope.() -> Unit = {
            // Deleted, its face stands unrotated (report 664).
            AdjustmentHead(session, ROTATION_OF, rotation.face, rotation.body) {
                held { all -> all.filterIndexed { at, _ -> at != index } }
            }
            PieceRows {
                FaceRotationEditor(session, holder.id, index, rotation) { changed ->
                    held { all -> all.mapIndexed { at, old -> if (at == index) changed else old } }
                }
            }
        }
        piece
    } + locations.map { (index, location) ->
        val placed = { next: List<FaceLocation> -> session.change(session.part.locatingIn(holder.id, next)) }
        val piece: @Composable ColumnScope.() -> Unit = {
            // Deleted, its face stands where what made it put it.
            AdjustmentHead(session, LOCATION_OF, location.face, location.body) { placed(holder.locationsHeld - location) }
            PieceRows {
                val check = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
                XyzField(Language.spoken.location(), location.location, check) { axis, written ->
                    val moved = location.copy(location = location.location.mapIndexed { at, old -> if (at == axis) written else old })
                    placed(holder.locationsHeld.mapIndexed { at, old -> if (at == index) moved else old })
                }
            }
        }
        piece
    }
}

/** The line an adjustment is headed by: [what] it is, a link to its face, and a cross that takes it away. */
@Composable
private fun AdjustmentHead(session: Session, what: String, face: FaceReference, body: BodyId?, onDelete: () -> Unit) =
    PieceLine(Modifier.testTag(INSPECTOR_ITEM)) {
        Caption(what)
        Box(Modifier.weight(1f)) { FaceLink(session, face, body) }
        FieldButton(DittoIcons.Close, DELETE_TITLE, Modifier.testTag(ITEM_DELETE), onClick = onDelete)
    }

/** Marks the line each face adjustment is headed by, its link to the face and its cross. */
const val INSPECTOR_ITEM = "inspector-item"
const val ITEM_LINK = "item-link"
const val ITEM_DELETE = "item-delete"

/** [face] by its name, a link that picks it on the model, as every name of a thing in the inspector is. */
@Composable
private fun FaceLink(session: Session, face: FaceReference, body: BodyId?) {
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
    val pick = {
        if (picking) {
            view.pickingFace = null
        } else {
            view.pickingFace = holder
            view.pickingAxisOf = index
        }
    }
    val principal = rotation.about as? RotationAxis.Principal
    PropertyRow(Language.spoken.axis()) {
        val name = turnAxisName(session, rotation.about)
        ReferenceField(
            name.takeUnless { picking },
            pick,
            Language.spoken.axis(),
            Modifier.weight(1f).testTag("$PICK_FIELD:${Language.spoken.axis()}"),
            icon = Icons.Outlined.HorizontalRule,
            placeholder = PICK_AXIS_LINE,
            open = picking,
        )
    }
    // The model's axes have no place to be clicked on it: they are chosen here.
    Choice("", Axis.entries, principal?.axis, { it?.name.orEmpty() }, colour = { it?.let(::colourOf) ?: Color.Unspecified }) { axis ->
        if (picking) view.pickingFace = null
        val chosen = checkNotNull(axis)
        set(rotation.copy(about = principal?.copy(axis = chosen) ?: RotationAxis.Principal(chosen)))
    }
    principal?.let { through ->
        XyzField(Language.spoken.through(), through.origin, expressionCheck(scope, Dimension.LENGTH)) { at, written ->
            set(rotation.copy(about = through.copy(origin = through.origin.mapIndexed { place, old -> if (place == at) written else old })))
        }
    }
    NumberField(Language.spoken.angle(), rotation.angle, expressionCheck(scope, Dimension.ANGLE), { set(rotation.copy(angle = it)) })
}

/** Marks a field that takes a pick on the model, after its label. */
const val PICK_FIELD = "pick-field"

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
