package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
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
    val items = holders.flatMap { adjustmentsOf(session, it, shows) }
    if (items.isEmpty()) return
    InspectorSection(Panel.FACE_ADJUSTMENTS, FACE_ADJUSTMENTS) {
        ItemList(items, picked = null, onPick = {})
        after()
    }
}

/**
 * The adjustments [holder] holds of the faces [shows] takes: for a rotation, the axis it rotates about, an edge or
 * round face's axis it was picked about, X, Y or Z through a point, or a construction line of the part, and how far;
 * for a location, where the face stands.
 */
@Composable
private fun adjustmentsOf(session: Session, holder: Feature, shows: (FaceReference, BodyId?) -> Boolean): List<ListItem<Any>> {
    val rotations = holder.rotationsHeld.withIndex().filter { (_, rotation) -> shows(rotation.face, rotation.body) }
    val locations = holder.locationsHeld.withIndex().filter { (_, location) -> shows(location.face, location.body) }
    return rotations.map { (index, rotation) ->
        val held: ((List<FaceRotation>) -> List<FaceRotation>) -> Unit = { change ->
            session.update(holder.id) { it.holding(change(it.rotationsHeld)) }
        }
        // Deleted, its face stands unrotated (report 664).
        val removes = { held { all -> all.filterIndexed { at, _ -> at != index } } }
        adjustment(session, listOf(holder.id, ROTATION_OF, index), ROTATION_OF, rotation.face, rotation.body, removes) {
            FaceRotationEditor(session, holder.id, index, rotation) { changed ->
                held { all -> all.mapIndexed { at, old -> if (at == index) changed else old } }
            }
        }
    } + locations.map { (index, location) ->
        val placed = { next: List<FaceLocation> -> session.change(session.part.locatingIn(holder.id, next)) }
        // Deleted, its face stands where what made it put it.
        val removes = { placed(holder.locationsHeld - location) }
        adjustment(session, listOf(holder.id, LOCATION_OF, index), LOCATION_OF, location.face, location.body, removes) {
            val check = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
            XyzField(Language.spoken.location(), location.location, check, showUnit = false) { axis, written ->
                val moved = location.copy(location = location.location.mapIndexed { at, old -> if (at == axis) written else old })
                placed(holder.locationsHeld.mapIndexed { at, old -> if (at == index) moved else old })
            }
        }
    }
}

/** An adjustment in its list: [what] it is, a link to its [face], a cross that takes it away, and what it holds, always open. */
@Composable
private fun adjustment(
    session: Session,
    key: Any,
    what: String,
    face: FaceReference,
    body: BodyId?,
    onDelete: () -> Unit,
    holds: @Composable ColumnScope.() -> Unit,
): ListItem<Any> {
    val target = watched(session, face, body) { session.faceKeyOf(face, body) }?.let { Selection.Faces(listOf(it)) }
    return ListItem(
        key,
        Names.ofFace(session.part, face.value, session.evaluation),
        before = what,
        onFollow = target?.let { { session.follow(it) } },
        onPoint = { over -> target?.let { session.point(it, over) } },
        settings = holds,
        open = true,
        trail = { IconButton(DittoIcons.Close, DELETE_TITLE, onDelete, Modifier.testTag(ITEM_DELETE), IconSize.Small) },
        modifier = Modifier.testTag(INSPECTOR_ITEM),
    )
}

/** Marks the line each face adjustment is headed by, its link to the face and its cross. */
const val INSPECTOR_ITEM = "inspector-item"
const val ITEM_DELETE = "item-delete"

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
