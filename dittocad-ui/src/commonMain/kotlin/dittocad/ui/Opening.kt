package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.assembly
import dittocad.model.evaluation.makerOf

/**
 * How [selection] opens as an edit context: a part, an element, a sketch, or a feature with a context of its own; null
 * where it has none. A double click on the model or on a row, and Edit on a menu, all open through it (regression case 293).
 */
fun opening(session: Session, selection: Selection): (() -> Unit)? {
    val view = session.view
    val open = view.sketch.feature ?: view.operation
    return when (selection) {
        is Selection.Part -> selection.id.takeIf { !view.inPart || it != session.seenAs }?.let { ({ view.enterPart(it) }) }
        is Selection.Assembly -> selection.id.takeIf { view.inPart || it != view.assembly }?.let { ({ view.enterAssembly(it) }) }
        is Selection.Element -> selection.id.takeIf { it != view.editing || open != null }?.let { ({ view.enter(it) }) }
        is Selection.Feature -> when {
            selection.id == open -> null
            session.part.featureOrNull(selection.id)?.definition is SketchFeature ->
                ({ session.openSketch(selection.id) })
            session.hasContext(selection.id) -> ({ session.openFeatureEditor(selection.id) })
            else -> null
        }
        else -> null
    }
}

/**
 * What Edit, on Enter or a menu, does with what is picked, whatever it is: opens its edit context where it has one; else,
 * as a tap on it does, opens the size of the first handle it shows to type, which clicking off takes and Escape puts
 * back: a face of a volume opens the size that moves it. Edges, vertices, picks of several kinds and volumes show no
 * handle of their own: they open what they belong to, as one level up of them is. Null where none of those is.
 */
fun editing(session: Session): (() -> Unit)? {
    val selection = session.view.selection
    // Several rows open their settings together, never one of them alone (docs/decisions.md, 15).
    selection.severalRows()?.let { rows -> return { session.focusShared(rows) } }
    return opening(session, selection) ?: firstHandleTap(session) ?: ownerOf(session, selection)?.let { opening(session, it) }
}

/** The rows of the elements panel picked together, each a thing of its own; null where faces, edges or points are among them. */
private fun Selection.severalRows(): List<Selection>? = (this as? Selection.Rows)?.rows?.takeIf { rows -> rows.all(::isThingRow) }

private fun isThingRow(row: Selection) =
    row is Selection.Feature || row is Selection.Element || row is Selection.Body || row is Selection.Part || row is Selection.Assembly

/** As a tap on the first handle the selection shows that drags: its size opened to type. */
private fun firstHandleTap(session: Session): (() -> Unit)? = handlesShown(session)
    ?.let { (feature, handles) -> handles.firstOrNull { it.drags }?.let { handle -> { session.tapped(feature, listOf(handle)) } } }

/**
 * Whether Edit is offered for what is picked: what has an edit context, faces, whose sizes it opens, and picks whose
 * owner has an edit context. Asked of what is picked alone, never by working out the handles, as the action bar asks it
 * each time the pick changes.
 */
fun editable(session: Session): Boolean {
    val selection = session.view.selection
    return selection is Selection.Faces || selection.severalRows() != null || opening(session, selection) != null ||
        ownerOf(session, selection)?.let { opening(session, it) } != null
}

/**
 * The one thing picks with no handle of their own all belong to, as [wholeOf] finds it for each (edges, vertices,
 * several kinds together); for volumes, the feature that made them or whose tool they are, as their row stands for it.
 * Null where they belong to more than one thing, or for any other selection.
 */
private fun ownerOf(session: Session, selection: Selection): Selection? = when (selection) {
    is Selection.Edges -> picksOwner(session, selection.edges.map(Pick::OnEdge))
    is Selection.Vertices -> picksOwner(session, selection.vertices.map(Pick::OnVertex))
    is Selection.Mixed -> picksOwner(
        session,
        selection.faces.map(Pick::OnFace) + selection.edges.map(Pick::OnEdge) + selection.vertices.map(Pick::OnVertex) +
            selection.datums.map(Pick::OnDatum),
    )
    is Selection.Body -> volumesOwner(session, listOf(selection.id))
    is Selection.Bodies -> volumesOwner(session, selection.ids)
    else -> null
}

/** What [picks] all belong to, one level up of each, where it is one thing. */
private fun picksOwner(session: Session, picks: List<Pick>): Selection? = picks.map { wholeOf(session, it) }.distinct().singleOrNull()

/** What volumes [ids] belong to, where it is one feature: the one that made them, or whose tool they are. */
private fun volumesOwner(session: Session, ids: List<BodyId>): Selection? = ids
    .map { toolOf(it.value) ?: it.creator }.distinct().singleOrNull()
    ?.let(session.part::featureOrNull)
    ?.let { session.part.childOf(session.view.editing, it.id)?.let(Selection::Element) ?: Selection.Feature(it.id) }

/**
 * Opens [feature] for editing, the one way every way in does (a double click, Enter, Edit on a menu, a failure's fix):
 * a sketch opens to draw in; anything else in its own edit context as a tool, picks and values there to change, failed
 * or not, with [focus], or the value it is made around, open and selected to type over.
 */
fun Session.openFeatureEditor(feature: FeatureId, focus: SizeField? = null) {
    val definition = part.featureOrNull(feature)?.definition ?: return
    if (definition is SketchFeature) return openSketch(feature)
    if (view.operation != feature) view.enter(view.editing, feature)
    (focus ?: leadingSize(definition))?.let { view.opening = Opening(feature, it) }
}

/**
 * What [pick] belongs to, whole, one level up from it: while the document is looked at whole, its part; in a part, the
 * element of the edit context it was made in, else the feature that made it. A face is made by its maker; an edge or a
 * vertex by the last, in the order the model is made, of the makers of the faces that meet there, as a hole's rim is the
 * hole's.
 */
fun wholeOf(session: Session, pick: Pick): Selection? {
    val view = session.view
    val body = when (pick) {
        is Pick.OnFace -> pick.key.body
        is Pick.OnEdge -> pick.key.body
        is Pick.OnVertex -> pick.key.body
        is Pick.OnDatum -> null
    }
    if (!view.inPart) return body?.let { Selection.Part(view.drawing.partOf(it)) }
    val feature = when (pick) {
        is Pick.OnFace -> makerOf(pick.key)
        is Pick.OnEdge -> lastMaker(session, pick.key.faces)
        is Pick.OnVertex -> lastMaker(session, pick.key.faces)
        is Pick.OnDatum -> pick.feature
    } ?: return null
    return session.part.childOf(view.editing, feature)?.let(Selection::Element) ?: Selection.Feature(feature)
}

/** The maker of [faces] made last, as the model is made. */
internal fun lastMaker(session: Session, faces: Set<FaceName>): FeatureId? {
    val order = session.evaluation.order
    return faces.map { makerOf(it) }.distinct().maxByOrNull { order.indexOf(it) }
}

/**
 * A double click on [pick] climbs one level (regression case 292): it selects what the pick belongs to, whole, and opens it
 * only where that whole was selected already, before the double click's first click or by it. On nothing, it goes back
 * up one edit context. A face of what is not selected selects it first, as every pick does (owner, 2026-11-20); once it
 * is selected, a double click on its face opens the feature that made it, wherever it was made (report 647), and a face
 * of a composite seen as one solid opens the composite.
 */
fun climb(session: Session, pick: Pick?, before: Selection) {
    val whole = pick?.let { wholeOf(session, it) } ?: return backUp(session)
    // Not selected yet, the double click selects it, whatever it is; only the next one opens it (owner, 2026-11-20).
    if (whole != before && whole != session.view.selection) return session.view.select(whole)
    val face = (pick as? Pick.OnFace)?.key?.takeIf { session.view.inPart }
    // A face of a composite seen as one solid opens the composite, as a volume's face opens the volume's tool: none of
    // its children made it, as far as anything outside it knows (owner, 2026-11-20).
    face?.let(session::compositeOf)?.let { return session.view.enter(it) }
    face?.let { makerOpening(session, makerOf(it)) }?.let { return it() }
    opening(session, whole)?.invoke()
}

/**
 * How the feature that made a face, [maker], opens from a double click on the face: in the edit context of the element
 * it was made in, opened with it where that is not the one open; null where it has no context of its own to open, or is
 * open already.
 */
private fun makerOpening(session: Session, maker: FeatureId): (() -> Unit)? {
    val view = session.view
    val made = session.part.featureOrNull(maker) ?: return null
    if (maker == view.operation || maker == view.sketch.feature) return null
    return when {
        made.element == view.editing -> opening(session, Selection.Feature(maker))
        made.definition is SketchFeature || !session.hasContext(maker) -> null
        else -> (
            {
                view.enter(made.element, maker)
                session.openFeatureEditor(maker)
            }
            )
    }
}

/** Back up one edit context: out of an operation's, out of the element edited in place, out of the part, or out of the assembly. */
private fun backUp(session: Session) {
    val view = session.view
    when {
        !view.inPart -> view.leaveAssembly()
        view.operation != null -> view.enter(view.editing)
        else -> view.editing?.let { view.enter(session.part.element(it).parent) } ?: view.enterPart(null)
    }
}

/**
 * What the edit context open stands for as a selection: an operation's own context, else the element edited; looked at
 * whole, the assembly open.
 */
fun PartView.opened(): Selection = when {
    !inPart -> assembly?.let(Selection::Assembly) ?: Selection.Empty
    else -> operation?.let(Selection::Feature) ?: editing?.let(Selection::Element) ?: Selection.Empty
}

/**
 * Opens [assembly]'s edit context, looked at whole, or with null goes to the document's own level; what is opened is
 * what is selected.
 */
fun PartView.enterAssembly(assembly: AssemblyId?) = steps.taking {
    this.assembly = assembly
    enterPart(null)
}

/** Goes out of the assembly open to the one holding it, or to the document's own level. */
fun PartView.leaveAssembly() = assembly?.let { enterAssembly(session.document.assembly(it).parent) }
