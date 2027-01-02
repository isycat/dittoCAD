package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.Feature
import dittocad.model.evaluation.heldBy
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.planeReadBy
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.annotate

/**
 * The sizes on the model as one view sees them: [driven], those to edit where they are drawn, what setting one does,
 * [set], and [notes], those only read off the model.
 */
internal class SizesSeen(
    val driven: List<DrivenSize>,
    val set: (DrivenSize, String) -> Unit,
    val notes: List<Annotation>,
    val lock: (DrivenSize) -> Unlocking? = { null },
)

/**
 * The sizes [session]'s selection shows on the model, found again only where what they are found from changed: what
 * is selected, made, typed into or set to show, never the view. As the view turns, each size only chooses again among
 * the places found for it ([SizesKept.found]), as the handles choose their side ([HandlesKept]).
 */
internal class SizesKept(session: Session) {
    val found: ByView<SizesSeen> by derivedStateOf {
        workedOut++
        sizesFound(session)
    }

    /** How many times they were found: work, counted. */
    var workedOut = 0
        private set
}

/** No sizes to show, whichever way the view looks: a turn of the view never asks after it. */
internal val EMPTY_SIZES: ByView<SizesSeen> = unturned(SizesSeen(emptyList(), { _, _ -> }, emptyList()))

/**
 * The sizes the selection shows: those the viewport lets be edited where they are, with relations of two picked faces
 * and the move typed for a picked face among the handles shown, then those only shown; each placed for a view.
 */
internal fun sizesFound(session: Session): ByView<SizesSeen> {
    if (session.view.images.scaling != null) return session.scaleLineSize()?.let(::unturned) ?: EMPTY_SIZES
    if (session.view.selection == Selection.Empty && session.view.sketch.feature == null && session.view.editingSize == null) {
        return EMPTY_SIZES
    }
    val own = FaceSizesFound(session)
    val feature = sizedFeature(session)
    val listed = sizesListed(session, session.evaluation.parameters.inScope, own, feature)
    val lock = session.locksForSizes(feature)
    val relations = relationSizes(session)
    val notes = notesFound(session, own)
    // The handles shown size a picked face's move, or the one tapped to type: asked of their own holder only then.
    val face = (session.view.selection as? Selection.Faces)?.faces?.size == 1
    val handled = face || session.view.editingSize != null
    return ByView { view ->
        val handles = if (handled) session.handlesKept.found?.seenBy(view.camera) else null
        val (sizes, set) = withRelationSizes(session, listed.at(view), relations, handles)
        SizesSeen(sizes, set, notes.of(view, sizes), lock)
    }.once()
}

/**
 * The sizes the viewport lets be edited where they are: an open sketch's dimensions, or the selected feature's driven
 * sizes; and what setting one does.
 */
private fun sizesListed(
    session: Session,
    values: Map<String, Quantity>,
    own: FaceSizesFound,
    feature: Feature?,
): ByView<Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>> {
    (openSketchSizes(session, values) ?: typedTurn(session))?.let { return it }
    // A selected face shows its own sizes; a selected feature all of them.
    val face = (session.view.selection as? Selection.Faces)?.faces?.singleOrNull()
    // An extrusion of a sketch selected shows its sketch's sizes and its distance, each set where it is defined.
    feature?.takeIf { face == null }?.let { session.sweptSketchSlots(it) }?.let { swept ->
        // Its sketch's sizes stand where the volume stands, carried by its own location and rotation.
        val motion = session.ownMotionOf(feature.id)?.carry
        return swept.sizes.map { it.carried(motion) to swept.set }
    }
    val drivenOf = { on: ((Vec3) -> Boolean)? ->
        feature?.let { made ->
            drivenSlots(
                made,
                values,
                on,
                session.view.shown,
                session::solvedSketch,
                session.evaluation.tools[made.id],
                session.evaluation.frameOf(made.element),
                session.ownMotionOf(made.id)?.carry,
                session.evaluation.planeReadBy(session.part, made.id),
                session.evaluation.heldBy(made.id),
            )
        } ?: unturned(emptyList())
    }
    val drivenHere = feature?.let { made -> drivenHere(session, made, face, drivenOf, own) } ?: unturned(emptyList())
    val picked = session.view.selection
    val shown = when {
        // Picked edges or vertices show what they measure, a number of their feature that drives it standing for it
        // there, named and edited as on a face (one matcher, drivenAt).
        // What no number drives is set by moving the face that ends it, or the round face it is the radius of.
        picked is Selection.Edges || picked is Selection.Vertices -> lineSizesTyped(session, picked, drivenOf(null))
        // Several faces' main sizes, each typed into where a face moves to set it.
        face == null -> listOfNotNull(
            drivenHere,
            waitingOrigin(session),
            (picked as? Selection.Faces)?.faces?.takeIf { it.size > 1 }?.let { severalTyped(session, it, drivenHere) },
        ).all()
        // A blend's size drawn on the picked face it made: a fillet's radius, a chamfer's distance from its edge.
        feature?.definition is BlendFeature -> drivenHere
        else -> withTyped(session, faceDriven(session, face, drivenHere, own)) { drivenOf(null) }
    }
    // Each where it was dragged to, and dragged on by its text.
    val placed = feature?.let { made -> shown.map { sizes -> sizes.map { session.movable(made, it) } } } ?: shown
    val set = { size: DrivenSize, expression: String -> session.setShownSize(face, feature?.id, size, expression) }
    return placed.map { it to set }
}

/**
 * The sizes [feature] drives, on the picked [face] where one is ([drivenOf] finds them on what keeps them); a code
 * volume's its script's numbers drive, each on a face it made.
 */
private fun drivenHere(
    session: Session,
    feature: Feature,
    face: FaceKey?,
    drivenOf: (((Vec3) -> Boolean)?) -> ByView<List<DrivenSize>>,
    own: FaceSizesFound,
): ByView<List<DrivenSize>> {
    val driven = drivenOf(face?.let(::onFaceOf))
    val code = session.takeIf { face == null && it.evaluation.scripts[feature.id] != null }?.codeSizes(feature.id, own::of)
    return code?.let { driven.together(code) { numbers, coded -> numbers.ifEmpty { coded } } } ?: driven
}

/** What picked edges or vertices measure, a number of their feature, of [numbers], that drives one standing for it there. */
private fun lineSizesTyped(session: Session, picked: Selection, numbers: ByView<List<DrivenSize>>): ByView<List<DrivenSize>> =
    lineSizes(session, picked).together(numbers) { shown, driven -> shown.mapNotNull { drivenAt(it, driven) } }
        .together(pickedSpanFound(session)) { numbered, typed ->
            keyedApart(numbered + listOfNotNull(typed?.takeIf { !drawnDriven(it.annotation, numbered, blended = false) }))
        }

/** Several picked [faces]' main sizes but those [driven] draws, each typed into where a face moves to set it. */
private fun severalTyped(session: Session, faces: List<FaceKey>, driven: ByView<List<DrivenSize>>): ByView<List<DrivenSize>> {
    val bodies = faces.map { it.body }.distinct()
    // What moves to set each is the same wherever the view draws it: each place asked once.
    val typed = Answers<Pair<Annotation, Int>, DrivenSize>()
    return mainOfSeveral(session, faces).together(driven) { sizes, numbers ->
        sizes.filterNot { drawnDriven(it, numbers, blended = false) }
            .mapIndexedNotNull { index, size -> typed.of(size to index) { session.pickedSizeOf(size, bodies, index) } }
    }
}

/** The open sketch's dimensions, each set in the sketch; null with no sketch open. */
private fun openSketchSizes(
    session: Session,
    values: Map<String, Quantity>,
): ByView<Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>>? {
    val sketching = session.view.sketch.feature ?: return null
    val sketch = sketchOf(session, sketching)
    val solved = session.evaluation.sketches[sketching]
    if (sketch == null || solved == null) return null
    val sizes = sketchSizesShown(sketch, solved, values)
    val shown = sizes.map { it.dragged(session, sketching, solved.frame) }
    return unturned(
        shown to { size, expression ->
            sizes.firstOrNull { it.shown.key == size.key }?.let { chosen -> session.editSketch(sketching) { chosen.set(it, expression) } }
        },
    )
}

/**
 * The angle the open move tool turns by about the line picked, while it waits for one typed: written past its ring,
 * where it opens for typing as any size does, and turning what moves by that much from where it stood as the box opened,
 * however many values are taken live on the way (regression case 609).
 */
private fun typedTurn(session: Session): ByView<Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>>? {
    if (session.view.editingSize != HandleName.TURN_ABOUT_LINE || session.view.tool?.about == null) return null
    val ring = session.toolHandles()?.second?.singleOrNull { it.name == HandleName.TURN_ABOUT_LINE } ?: return null
    val set = { _: DrivenSize, expression: String ->
        // Each value taken, live or on Enter, is the whole turn from where the box opened, never one more past the last.
        session.typed.back()
        session.turnBy(expression)
    }
    return ByView { view ->
        val (width, height) = view.size
        val note = gizmoReach(ring, view.camera, width, height, view.labelPixels)?.let { reach ->
            Annotation.Note(ring.at + ring.direction * reach, startingAngle(0.0), fixed = true)
        }
        listOfNotNull(note?.let { DrivenSize(HandleName.TURN_ABOUT_LINE, startingAngle(0.0), it, dimension = Dimension.ANGLE) }) to set
    }
}

/** [own] sizes of a picked face, with the size a handle clicked opened for typing, of [whole], though the face shows others (report 484). */
private fun withTyped(session: Session, own: ByView<List<DrivenSize>>, whole: () -> ByView<List<DrivenSize>>): ByView<List<DrivenSize>> {
    val typing = session.view.editingSize ?: return own
    return own.together(whole()) { shown, sizes ->
        if (shown.any { it.key == typing }) shown else shown + sizes.filter { it.key == typing }
    }
}

/**
 * The coordinate an arrow of the move handle sets, while that arrow waits for a value: written past its arrow's head,
 * where it opens for typing as any size does.
 */
private fun waitingOrigin(session: Session): ByView<List<DrivenSize>>? {
    val axis = HandleName.ORIGIN.indexOf(session.view.editingSize)
    val feature = (session.view.selection as? Selection.Feature)?.id?.let { id -> session.part.featureOrNull(id) }
    val written = feature?.let { originOf(it.definition) }
    val arrow = feature?.takeIf { axis >= 0 }?.let {
        originHandlesOf(it, session.evaluation.parameters.inScope, session.evaluation.frameOf(it.element)).getOrNull(axis)
    }
    if (written == null || arrow == null) return null
    val text = Units.onModel.length(arrow.length)
    return ByView { view ->
        val (width, height) = view.size
        gizmoReach(arrow, view.camera, width, height, view.labelPixels)?.let { reach ->
            val note = Annotation.Note(arrow.at + arrow.direction * reach, text, fixed = true)
            listOf(DrivenSize(HandleName.ORIGIN[axis], written[axis], note))
        }.orEmpty()
    }
}

/** The feature whose sizes the selection shows and edits: a selected feature, or the one that made a selected face. */
private fun sizedFeature(session: Session): Feature? {
    val id = when (val selection = session.view.selection) {
        is Selection.Feature -> selection.id
        is Selection.Faces -> selection.faces.singleOrNull()?.let { session.seenMakerOf(it) }
        // Edges and vertices the feature that made them, as a double click climbs to it; none on a composite seen whole.
        is Selection.Edges, is Selection.Vertices ->
            lastMaker(session, linePicksFaces(selection)).takeIf { session.view.inPart && !session.picksInComposite(selection) }
        else -> null
    }
    return session.part.featureOrNull(id)
}

/** The faces picked edges or vertices lie on, all of them. */
private fun linePicksFaces(selection: Selection): Set<FaceName> = when (selection) {
    is Selection.Edges -> selection.edges.flatMapTo(HashSet()) { it.faces }
    is Selection.Vertices -> selection.vertices.flatMapTo(HashSet()) { it.faces }
    else -> emptySet()
}

/**
 * A picked face's own sizes that a number of its feature gives: each drawn where the face's own size is, edited in
 * place; and the size its handle sets while the handle waits for a value. Never a size of the feature the face does not
 * have itself.
 */
private fun faceDriven(session: Session, face: FaceKey, driven: ByView<List<DrivenSize>>, own: FaceSizesFound): ByView<List<DrivenSize>> {
    val sizes = own.of(face)
    // What sets each of the face's own sizes is the same wherever the view draws it: each place asked once.
    val coded = Answers<Annotation, DrivenSize>()
    val spans = Answers<Pair<Annotation, Int>, DrivenSize>()
    val editing = session.view.editingSize
    return sizes.together(driven) { shown, numbers ->
        val matched = shown.mapNotNull { size -> drivenAt(size, numbers) ?: coded.of(size) { session.codeDriven(face, size) } }
        // What no number drives is set by moving the face it ends on, as a face move (report 371); a radius by moving the
        // round face it is the radius of.
        val moved = shown.filterIsInstance<Annotation.Span>().filter { span -> matched.none { sameSize(it.annotation, span) } }
            .mapIndexedNotNull { index, span -> spans.of(span to index) { session.faceSpanSize(face, span, index) } } +
            shown.filterIsInstance<Annotation.Radius>().filter { radius -> matched.none { sameRadius(it.annotation, radius) } }
                .mapIndexedNotNull { index, radius -> spans.of(radius to -1 - index) { session.faceRadiusSize(face, radius, index) } }
        val waiting = editing?.let { label -> numbers.firstOrNull { it.label == label } }
            ?.takeIf { w -> matched.none { it.label == w.label } }
        keyedApart(matched + moved + listOfNotNull(waiting))
    }
}

/**
 * Picked faces' own sizes, as the view is set to show them: their main ones, or every edge's. Each face's found once,
 * and placed once for each view, however many ask for it.
 */
private class FaceSizesFound(private val session: Session) {
    private val found = HashMap<FaceKey, ByView<List<Annotation>>>()

    fun of(face: FaceKey): ByView<List<Annotation>> = found.getOrPut(face) { ownSizesOf(session, face).once() }
}

private fun ownSizesOf(session: Session, picked: FaceKey): ByView<List<Annotation>> {
    val face = session.view.shown.asDrawn(picked)
    // Every edge's sizes are worked out only where they are shown: each finds its outward side by a point-in-face test,
    // which a turning frame of the overall sizes never needs (motor encoder, a face picked: BenchFrameProbe 2026-11-17).
    val all = ByView { view ->
        annotate(face, view.camera.target - view.camera.eye, notation = Units.onModel).filterNot { it is Annotation.Note }
    }
    if (session.view.faceSizes != FaceSizes.OVERALL) return all
    val main = mainSizesPlaced(face, Units.onModel) ?: return all
    return ByView { view -> main(view.over, view.camera.up) }.steady()
}

/**
 * What the selection shows besides the sizes a feature drives: one face's sizes, overall or edge by edge as the view
 * is set, placed by what [over] says they would be drawn over, only its area where [driven] sizes of its feature stand
 * for its edges; or what relates two faces, most telling first, as the least distance between them; or what picked
 * edges or vertices measure; or what lies between two picks of different kinds; or the net volume of volumes picked.
 */
internal fun annotationsOf(
    session: Session,
    driven: List<DrivenSize> = emptyList(),
    over: (Vec3) -> Over = { Over.AIR },
): List<Annotation> = notesFound(session, FaceSizesFound(session)).of(SizeView(session.view.camera, over = over), driven)

/** [annotationsOf], found once: each placed for a view, beside the sizes drawn to edit. */
private fun notesFound(session: Session, own: FaceSizesFound): Notes = when (val picked = session.view.selection) {
    // A length or a distance typed where it is drawn is drawn once, as the size to type.
    is Selection.Edges -> {
        val lines = lineSizes(session, picked)
        // Two edges show the least distance between them within their ends too, where what is shown is not it.
        // What two edges show is the same whichever way the view looks: the least between them is found once for it.
        val least = picked.edges.takeIf { it.size == 2 }?.let { (a, b) ->
            { shown: List<Annotation> -> withLeast(session.view.shown, Pick.OnEdge(a), Pick.OnEdge(b), shown, Units.onModel) }
        }
        val withLeastOf = Answers<List<Annotation>, List<Annotation>>()
        return Notes { view, driven ->
            lines.at(view).filterNot { size -> drawnDriven(size, driven, blended = false) }.let { shown ->
                least?.let { withLeastOf.of(shown) { it(shown) } } ?: shown
            }
        }
    }
    is Selection.Vertices -> {
        val lines = lineSizes(session, picked)
        Notes { view, driven -> lines.at(view).filterNot { size -> drawnDriven(size, driven, blended = false) } }
    }
    // Any two picks, construction geometry among them, show the least distance between them.
    is Selection.Mixed -> (picked.each() + picked.datums.map(Pick::OnDatum)).takeIf { it.size == 2 }?.let { (a, b) ->
        withLeast(
            session.view.shown,
            a,
            b,
            between(session.view.shown.asDrawn(a), session.view.shown.asDrawn(b), Units.onModel),
            Units.onModel,
            session.evaluation.datums,
        )
    }.orEmpty().let { Notes { _, _ -> it } }
    // A part picked whole, the document looked at whole, says how it can still move, over its middle.
    is Selection.Part -> (session.freedomShown(picked.id) + session.partDragSnapShown()).let { Notes { _, _ -> it } }
    // Two parts picked whole show the least clearance between them. A collision is a warning, its overlap drawn, never
    // written on the model (regression case 573).
    is Selection.Rows -> session.partClearanceShown().let { Notes { _, _ -> it } }
    Selection.Empty -> Notes { _, _ -> emptyList() }
    // How much space volumes picked take up is read in the inspector, never written on the model.
    else -> facesShow(session, (picked as? Selection.Faces)?.faces.orEmpty(), own)
}

/** What is only read off the model, as a view sees it, beside the sizes drawn to edit. */
private fun interface Notes {
    fun of(view: SizeView, driven: List<DrivenSize>): List<Annotation>
}

/** What picked edges or vertices measure, as they are drawn: lengths, radii, angles, distances, where a vertex stands. */
private fun lineSizes(session: Session, picked: Selection): ByView<List<Annotation>> = when (picked) {
    is Selection.Edges -> edgeSizesFacing(
        picked.edges.map(session.view.shown::asDrawn),
        { key -> session.view.shown.facesOf(key.body).filter { it.name in key.faces } },
        Units.onModel,
    ).let { sizes -> ByView { view -> sizes(view.camera.facing) }.steady().once() }
    is Selection.Vertices -> unturned(vertexSizes(picked.vertices.map(session.view.shown::asDrawn), Units.onModel))
    else -> unturned(emptyList())
}

/** The size typed into for one picked edge or two picked corners, as [pickedSpanSize] gives it, for each view. */
private fun pickedSpanFound(session: Session): ByView<DrivenSize?> {
    val sizes = session.pickedSpanShown() ?: return unturned(null)
    val typed = Answers<Annotation, DrivenSize>()
    return ByView { view -> sizes.at(view)?.let { (body, size) -> typed.of(size) { session.pickedSizeOf(size, listOf(body), 0) } } }
}

/** What picked [faces] show besides the sizes driven, placed by what each view draws them over. */
private fun facesShow(session: Session, faces: List<FaceKey>, own: FaceSizesFound): Notes = when (faces.size) {
    // Its own sizes, but those a number drives, which are drawn to be edited; and its area.
    1 -> {
        val face = faces.single()
        val blended = session.part.featureOrNull(makerOf(face))?.definition is BlendFeature
        val sizes = own.of(face)
        return Notes { view, driven -> sizes.at(view).filterNot { size -> drawnDriven(size, driven, blended) } }
    }
    0 -> Notes { _, _ -> emptyList() }
    // What relates the two, most telling first, then as many of their main sizes as leave the whole readable.
    // Those that a value typed sets stand with the sizes to edit.
    // One that a value typed sets, as the angle between faces sharing an edge, is drawn once, as that size.
    2 -> {
        val main = mainOfSeveral(session, faces)
        val related = drawnRelations(session).filter { it.move == null }.mapNotNull { it.drawn }
        return Notes { view, driven ->
            main.at(view).filterNot { drawnDriven(it, driven, blended = false) } +
                related.filterNot { drawn -> driven.any { it.annotation == drawn } }
        }
    }
    // Their main sizes, one for each size two of them share by an edge.
    else -> {
        val main = mainOfSeveral(session, faces)
        return Notes { view, driven -> main.at(view).filterNot { drawnDriven(it, driven, blended = false) } }
    }
}

/** Several picked [faces]' main sizes, as many as leave the whole readable beside what relates two of them. */
private fun mainOfSeveral(session: Session, faces: List<FaceKey>): ByView<List<Annotation>> {
    val room = MOST_SIZES - if (faces.size == 2) drawnRelations(session).size else 0
    val main = mainSizesOfPlaced(faces.map(session.view.shown::asDrawn), Units.onModel)
    return ByView { view -> main(view.over, view.camera.up).take(room) }.steady().once()
}

// At most this many sizes stand on several picked faces at once (regression case 372).
private const val MOST_SIZES = 4
