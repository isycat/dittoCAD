// It makes the scenes drawn of solids where they stand ([InPart]).
// It makes the scenes drawn, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.geometry.Offset
import com.isycat.compose.ditto.GridLook
import com.isycat.compose.ditto.HeldPress
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Joint
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PatternFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.MakersRead
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.sourceOf
import dittocad.viewport.Annotation
import dittocad.viewport.BLACK_LEVEL
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import dittocad.viewport.TangentEdges
import dittocad.viewport.fromWorld
import dittocad.viewport.withOwn
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * How [session]'s document is looked at and what in it is picked: whether a part is being edited, and the element of it
 * edited in place, the camera, the selection, the bodies hidden, what the pointer is on in a panel and a view to turn
 * to. None of it is part of the document; what is hidden is undone with it, so no hide, show or isolate loses anything.
 */
class PartView(internal val session: Session) {
    /** The questions of the view that shows this, which say the one that stands ([AskedQuestions]); null where none shows it. */
    internal var sharedQuestions: com.isycat.compose.ditto.Questions? = null

    /** The rows the elements panel shows, where they stand, for the arrow keys to step through. */
    val shownRows = ShownRows()

    /**
     * Which rows of the elements panel are folded or opened, and where its list is scrolled to: kept with the view, so
     * hiding the panel, or opening another tab and coming back, keeps them as they were (report 586).
     */
    val folds = TreeFolds()

    /** Whether a part is being edited, the session's [Session.part]; false while the document is looked at as a whole. */
    var inPart: Boolean by mutableStateOf(true)
        private set

    /**
     * The assembly whose edit context is open (regression case 580): looked at whole, only its parts are picked, the rest
     * faded, and what is added goes into it; it stays open under a part opened from it, for leaving the part to come back
     * to it. Null at the document's own level.
     */
    var assembly: AssemblyId?
        get() = assemblyOpen?.takeIf { id -> id in session.document.assembliesById }
        internal set(next) {
            assemblyOpen = next
        }
    private var assemblyOpen: AssemblyId? by mutableStateOf(null)

    /** The element being edited in place, or null for the part itself. */
    var editing: ElementId?
        get() = editingNow
        private set(next) {
            editingNow = next
            session.shownApart = next
        }
    private var editingNow: ElementId? by mutableStateOf(null)

    /** The feature being edited in its own context, inside [editing]: an operation, or any volume; null where none is. */
    var operation: FeatureId?
        get() = operationOpen
        private set(next) {
            // Opened, it notes where the history stood, for Cancel to take back all done in it. Left, applied or
            // cancelled, the size it had open for typing on the model closes with it, whatever key or button left it.
            if (next != operationOpen) {
                session.operationFrom = next?.let { session.historyLength }
                session.operationMaking = false
                editingSizeNow = null
            }
            operationOpen = next
        }
    private var operationOpen: FeatureId? by mutableStateOf(null)

    /** The feature whose edit context is open, with what of it the pointer is on, for a click to add or take away. */
    val inContext: ContextPicking? by derivedStateOf { operation?.takeIf { inPart }?.let(::ContextPicking) }

    /** The view's one camera, kept in the world's frame, and carried into the frame the model is drawn in. */
    internal val cameras = ViewCamera(framing(session.scene)) { session.viewFrame() }

    /**
     * The view's camera in the world's frame, whatever part the model is drawn from: what the cube and the grid show. Set,
     * as a view kept is restored, it is the world's as it is given, any turn dropped.
     */
    var worldCamera: Camera
        get() = cameras.world
        set(value) = cameras.changed { value.copy(turn = Transform.IDENTITY) }

    /**
     * The camera in the frame the model is drawn in ([viewFrame]): [worldCamera] carried there, never kept apart from it.
     * Set, it is carried back into the world's frame, its yaw and pitch the world's as they always are.
     */
    var camera: Camera
        get() = cameras.drawn
        set(value) {
            cameras.drawn = value
        }

    /** How many times the camera has changed: once a frame at most while the pointer drags, however fast it reports. */
    internal val cameraChanges: Long get() = cameras.changes

    /** How many times the model view has been drawn: once a frame at most, however fast the pointer reports. */
    internal var modelDraws = 0L

    /** How many times the field the grid shows in round several parts was worked out: work, counted and never timed. */
    internal var gridFields = 0L

    /** How many times the sizes and handles following the view were placed for a frame: zero while nothing follows. */
    internal var followingChecks = 0L

    /** How many times the move handle's arrows were laid out for a frame: zero while nothing selected has one. */
    internal var movingChecks = 0L

    /**
     * How many of those drawings showed the view turned or moved since the one before: the frames a turn of the view
     * composes for, once each however many times the camera was set within one.
     */
    internal var turnedDraws = 0L
    internal var lastDrawnCamera: Camera? = null

    /** The scene the viewport shows; null until it has shown one. */
    var painting: Scene? by mutableStateOf(null)
        internal set

    /**
     * Whether a frame of this view's model has reached the screen: set by what draws the model, off the window's thread,
     * the first time a frame drawing a scene with bodies is presented, never by the empty one a file shows while it
     * opens. Until then a file just opened is not yet to be seen, though it is meshed.
     */
    var presented: Boolean by mutableStateOf(false)
        internal set

    /** What the pointer looks things up in for the scene shown, kept while the view is not on the screen. */
    internal val picks = LastPicks()

    // The marks of the other parts' faces as last made, kept while they are marked alike.
    internal val marksKept = MarksKept()

    // The faces of the part's own bodies, hidden or not, by their makers, as last asked: held for the next step to go on
    // from, as what is shown is asked of another scene where any is hidden.
    internal var ownMade: MadeFaces? = null

    // The faces the open context acts on, and those a feature picked changed in place, as last found.
    internal val contextKept = KeptFaces()
    internal val changedKept = KeptFaces()

    /** How many times the pointer's place has been looked up under it, hovering: once a frame at most, however fast it reports. */
    internal var hoverPicks = 0

    /** How many steps handle drags have taken, each an edit: once a frame at most, however fast the pointer reports. */
    internal var handleSteps = 0

    /** How many times a drag on the model has turned or moved the view: once a frame at most, however fast it reports. */
    internal var viewSteps = 0

    /** How many times what the view turns about has been looked for: once as each turn starts, however long it goes on. */
    internal var pivotsFound = 0

    /** The camera as the view opened, before the model was evaluated, in the world's frame. */
    internal val openedOn = worldCamera

    var selection: Selection by mutableStateOf(Selection.Empty)
        private set

    /** What the user has hidden, and what showed before isolating; each change is a step undo takes back. */
    var hiding: Hiding by mutableStateOf(Hiding())
        internal set

    /** Bodies the user has hidden; kept through edits, dropped when their body is gone. */
    val hidden: Set<BodyId> get() = hiding.bodies

    /** Construction geometry and sketches the user has hidden, by the feature each is; dropped when the feature is gone. */
    val hiddenDatums: Set<FeatureId> get() = hiding.datums

    /** Whether only what was isolated shows, until isolating stops. */
    val isolated: Boolean get() = hiding.beforeIsolating != null

    /**
     * The operation whose tool volume is drawn: the one being edited in its context, else a cut, join or intersection
     * selected, or the one whose tool volume something picked is on; in the assembly as in its part, a cut of the part
     * edited picked in the list shows its tool where the part stands.
     */
    private val toolShown: FeatureId? by derivedStateOf(structuralEqualityPolicy()) {
        when {
            inPart && operation != null -> operation
            else -> when (val picked = selection) {
                is Selection.Feature -> picked.id.takeIf { session.part.isOperation(it) }
                // An element of cuts alone shows its first cut's tool, as the cut picked would: what isolating it shows.
                is Selection.Element -> toolsOf(picked).firstOrNull()?.takeIf {
                    session.evaluation.elementBodies[picked.id].isNullOrEmpty()
                }
                is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> picked.picks.let { picks ->
                    val bodies = picks.faces.map { it.body } + picks.edges.map { it.body } + picks.vertices.map { it.body }
                    bodies.firstNotNullOfOrNull(::toolOf)
                }
                else -> null
            }
        }
    }

    /**
     * Every part's bodies as the viewport draws them: the part being edited with the element being edited in its place,
     * the other parts' bodies around it, each under an id of its own, and the tool volume of an operation shown.
     */
    // The same drawing made again counts as no change: what is worked out from it, as which bodies each feature made,
    // is not worked out again for a pick that leaves it as it was (each face picked did, on 58 volumes).
    val drawing: Drawing by derivedStateOf(referentialEqualityPolicy()) {
        val tool = toolShown
        // What it is made of, each as itself: the scenes evaluation made, and what of them is drawn.
        val made = listOf(
            inPart,
            editing,
            operation,
            tool,
            hidden,
            session.active,
            session.seenAs,
            session.drawnResult.scene,
            // Every part's result, as one: each step of an edit makes it anew, a pick or a view placed anew leaves it.
            session.forDrawing.parts,
            // Which parts there are, in order: an edit of a part's features makes the document's list anew, not this.
            partsListed(session.document.parts),
            session.joined().placements,
            session.gesturing,
            peeksUnder,
            // The overlap of the collision picked, the one drawn (regression case 573): the same list while its pair's answer
            // stands, so a search going on draws nothing anew (Wabeco: a drawing a step while its pairs were asked).
            session.pickedCollision()?.takeUnless { inPart }?.let { session.colliding?.overlapOf(it) },
        )
        lastDrawing?.takeIf { it.first == made }?.second ?: drawingOf(tool).also { lastDrawing = made to it }
    }

    // The document's parts as the last drawing listed them, by their ids, and what stood for them in what it was made of.
    private var partsDrawn: Pair<List<Part>, Any>? = null

    /**
     * What stands for which parts [parts] lists, in order, in what a drawing is made of: the same while those are, however
     * often the list is made anew. Each step of a chamfer's drag made it anew, and the drawing with it, for the frames
     * that took no result (558 parts: 50 drawings in 60 frames for 20 results, 2026-11-24).
     */
    private fun partsListed(parts: List<Part>): Any {
        partsDrawn?.let { (was, listed) ->
            if (was === parts || (was.size == parts.size && parts.indices.all { was[it].id == parts[it].id })) {
                partsDrawn = parts to listed
                return listed
            }
        }
        return Any().also { partsDrawn = parts to it }
    }

    // The drawing last made, with what it was made of: a pick that leaves all that as it was, the tool shown among it,
    // gets the same drawing, and nothing made from it, its depth order or what the pointer picks on, is made again.
    private var lastDrawing: Pair<List<Any?>, Drawing>? = null

    // Each other part's volumes as last drawn: the scene they were drawn from, where they stood, and them as drawn there.
    // By the part's id's text: looked up by the id, every part of a large file boxed its id at each drawing.
    private val theirsDrawn = HashMap<String, TheirsDrawn>()

    /**
     * Another part's bodies as last drawn: for [scene], placed at [placed], where [placement] puts it, wherever the view
     * stands. Kept by those, so a drawing where none of them changed works out no placement of the part again.
     */
    private class TheirsDrawn(
        val scene: Scene,
        val placements: Map<PartId, Transform>,
        val placement: Transform?,
        val placed: Transform,
        val theirs: TheirBodies,
    )

    /** How many times another part's place was worked out for a drawing: again only where it moved. */
    internal var placesWorked = 0
        private set

    // The part opened, placed so for its scene, looked at whole: drawn again unmoved until either changes.
    private var ownDrawn: PlacedAhead? = null

    /**
     * Meshes of other parts moved to where they stand for the view, over its life, here or with the evaluation that
     * made them: what a drag costs in drawing, counted.
     */
    internal var meshesMoved = 0
        private set

    private fun drawingOf(toolShown: FeatureId?): Drawing {
        val drawnOwn = session.sceneFor(editing.takeIf { inPart }, operation.takeIf { inPart }, under = peeksUnder)
        val ownBodies = drawnOwn.bodies
        val tools = listOfNotNull(toolShown?.let(session::toolDrawn))
        // Outside a part's editing context its volumes take the part's own colour (regression case 511), and stand where
        // the part does, moved from where the view stands: as the engine placed them with the evaluation where it
        // placed them so, else here, once for the scene and the place, as the other parts are.
        val placedOwn = session.ownPlaced()
        val own = when {
            !inPart -> ownPlacedAt(drawnOwn, ownBodies, placedOwn)
            // Opened, while the others are placed for it the view stands where it stood: the part opened is drawn there.
            placedOwn != Transform.IDENTITY -> SceneBodies(ownBodies.map { it.movedBy(placedOwn).also { meshesMoved++ } })
            else -> drawnOwn.found
        }
        // The other parts stand where the assembly places them, wherever the view stands: the view's frame carries them
        // as they are drawn ([Scene.afterSeen]), so a part opened or left places none of them again (PERF-67).
        val seen = othersSeenFrom(session.viewFrame())
        val placements = session.joined().placements
        // An instance opened is drawn as the part edited, where it stands; its source among the others, where it stands.
        // Listed straight into lists of their size: a list of every part made on the way to each was made again.
        val seenAs = session.seenAs
        val document = session.document
        val others = othersNow(OthersKept.Source(document.parts, seenAs, session.forDrawing, placements, document.partsById))
        val after = others.bodies
        val aside = others.asideOf(seenAs)
        // With the document looked at whole, a tool stands where its part does, and where parts collide is drawn see-through
        // in red over them.
        val shownTools = if (inPart) {
            tools
        } else {
            tools.map { if (placedOwn == Transform.IDENTITY) it else it.movedBy(placedOwn) } + session.collisionBodies()
        }
        // The other parts' volumes drawn after the part's own as found for the drawing before, where nothing is hidden and
        // no tool shown: a step of one part's edit finds where its own volumes' faces stand alone.
        val joined = Scene(own, after, seen, aside)
        val scene = if (hidden.isEmpty() && shownTools.isEmpty()) {
            joined
        } else {
            (if (hidden.isEmpty()) joined else hiddenApart.of(joined, hidden.mapTo(HashSet()) { it.value })).withTools(shownTools)
        }
        // Hidden bodies kept: what selection groups are found in, as hiding a body never takes it out of a group.
        val whole = when {
            hidden.isEmpty() -> scene
            shownTools.isEmpty() -> joined
            else -> joined.withTools(shownTools)
        }
        return Drawing(scene, joined, others.sorted, session.seenAs, shownTools, whole)
    }

    private fun Scene.withTools(tools: List<SceneBody>): Scene = if (tools.isEmpty()) this else withOwn(found.then(tools))

    // The scene drawn last less what is hidden in it.
    private val hiddenApart = HiddenApart()

    // The other parts as last drawn, carried on to a drawing where only some changed since.
    private var othersKept: OthersKept? = null

    /**
     * The other parts drawn from [source]: where only some were made anew or placed elsewhere since the last drawing,
     * those alone drawn again ([OthersKept.again]); else each looked at.
     */
    private fun othersNow(source: OthersKept.Source): OthersKept {
        val others = othersKept?.again(source) { theirBodiesOf(it, source.placements) }?.also { othersCarried++ } ?: run {
            val kept = othersKept
            val theirs = theirsNow(source.parts.size) { into ->
                // The part seen as set aside as it was last drawn among the others, while there is such: each step of its
                // edit places it among them no more, as it is drawn as the scene's own.
                source.parts.forEach { part ->
                    val aside = if (part.id == source.seenAs) kept?.theirsOf(part.id) else null
                    into(aside ?: theirBodiesOf(part.id, source.placements))
                }
            }
            OthersKept.of(source, theirs, othersDrawnOf(theirs), othersOf(theirs), kept)
        }
        othersKept = others
        othersDrawn = others.theirs to others.bodies
        othersSorted = others.theirs to others.sorted
        return others
    }

    /** How many drawings drew the other parts again only where they changed: work, counted. */
    internal var othersCarried = 0
        private set

    // The other parts' bodies as last drawn, and them drawn in order after the part's own.
    private var othersDrawn: Pair<List<TheirBodies>, SceneBodies>? = null

    /**
     * The other parts' bodies as [each] hands them, [count] at most: the list drawn last while each is as it was then,
     * so a drawing where no other part changed lists none of them again.
     */
    private fun theirsNow(count: Int, each: ((TheirBodies) -> Unit) -> Unit): List<TheirBodies> {
        val last = othersDrawn?.first.orEmpty()
        var made: ArrayList<TheirBodies>? = null
        var at = 0
        each { their ->
            val into = made
            when {
                into != null -> into += their
                at < last.size && last[at] === their -> Unit
                else -> made = ArrayList<TheirBodies>(count).apply {
                    addAll(last.subList(0, at))
                    add(their)
                }
            }
            at++
        }
        return made ?: if (at == last.size) last else last.subList(0, at).toList()
    }

    /** [theirs]' bodies in order, as drawn last while they are the same. */
    private fun othersDrawnOf(theirs: List<TheirBodies>): SceneBodies {
        othersDrawn?.takeIf { it.first === theirs }?.let { return it.second }
        val bodies = ArrayList<SceneBody>(theirs.sumOf { it.bodies.size })
        theirs.forEach { their -> their.bodies.forEach { bodies += it } }
        return SceneBodies(bodies).also { othersDrawn = theirs to it }
    }

    /**
     * Part [part]'s bodies where its joints place it, among [placements], wherever the view stands: as last drawn where
     * neither it nor its result moved since, so a drag moves the meshes of the parts it moves alone, and its place is
     * worked out again only then (each edit step of one part placed all the RC buggy's 642 again; each part opened or
     * left placed them all again, PERF-67).
     */
    private fun theirBodiesOf(part: PartId, placements: Map<PartId, Transform>): TheirBodies {
        val result = session.forDrawing.resultOf(part) ?: session.unevaluated
        val drawn = theirsDrawn[part.value]?.takeIf { it.scene === result.scene }
        // Where its joints place it, as last found while the joints were placed so: looked up by its id, boxed, only
        // where they were placed again.
        val placement = if (drawn != null && drawn.placements === placements) drawn.placement else placements[part]
        if (drawn != null && drawn.placement == placement) return drawn.theirs
        placesWorked++
        val placed = placement ?: Transform.IDENTITY
        // Placed with the evaluation, off the window's thread, where it placed them as they stand now: a large file
        // opened placed every part's volumes in the one frame that took its result in (the RC buggy's, 327 MB).
        val bodies = drawn?.takeIf { it.placed == placed }?.theirs?.bodies
            ?: session.placedAhead(part, result.scene, placed)?.also { meshesMoved += it.moved }?.bodies
            ?: placedAmongOthers(part, result, placed) { meshesMoved++ }
        return TheirBodies(part, result.scene, bodies).also {
            theirsDrawn[part.value] = TheirsDrawn(result.scene, placements, placement, placed, it)
        }
    }

    // The other parts' bodies sorted by part, kept while each part's result is the one they were sorted from.
    private var othersSorted: Pair<List<TheirBodies>, OthersSorted>? = null

    /** How many times the other parts' bodies were sorted by part: again only where a part or its result changed. */
    internal var sortedOthers = 0
        private set

    /**
     * Which part each of [theirs]' bodies is of, and each part's bodies: sorted out again only where a part or its result
     * changed, not for each drawing (the RC buggy's every body at each step of a chamfer edited, 7 MB over sixty frames,
     * 2026-11-20). A body's id is its part's and its own, and stays as the part is moved.
     */
    private fun othersOf(theirs: List<TheirBodies>): OthersSorted {
        val kept = othersSorted?.let { (was, sorted) ->
            if (was === theirs) return@let sorted
            if (was.size != theirs.size || was.indices.any { was[it].part != theirs[it].part }) return@let null
            val changed = theirs.indices.filter { was[it].scene !== theirs[it].scene }
            if (changed.isEmpty()) return sorted
            // The parts made anew sorted again alone, as a part looked at whole edits one of many: every part's bodies were
            // sorted again at each step of a chamfer of the RC buggy's edited so (1.7 MB over sixty frames, 2026-11-20).
            sorted.with(changed.map { was[it] to theirs[it] }).also { othersSorted = theirs to it }
        }
        if (kept != null) return kept
        sortedOthers++
        return OthersSorted(theirs).also { othersSorted = theirs to it }
    }

    // The part opened's volumes, [bodies] of [drawn], looked at whole and placed at [placed].
    private fun ownPlacedAt(drawn: Scene, bodies: List<SceneBody>, placed: Transform): SceneBodies {
        val result = session.drawnResult
        val unmoved = placed == Transform.IDENTITY
        // Drawn as they are where each already is in the part's own colour: listed again only where one is not.
        if (unmoved && bodies.none { result.painting.outsideContext(it) !== it }) {
            return if (bodies === drawn.found.bodies) drawn.found else SceneBodies(bodies)
        }
        val place = { body: SceneBody -> result.painting.outsideContext(body).let { if (unmoved) it else it.movedBy(placed) } }
        return if (drawn === result.scene) ownPlacedAgain(drawn, placed, place) else SceneBodies(bodies.map(place))
    }

    // The part opened's scene [drawn] placed by [place] at [placed]: by the engine with the evaluation, else here, only
    // what an edit made anew since the drawing before.
    private fun ownPlacedAgain(drawn: Scene, placed: Transform, place: (SceneBody) -> SceneBody): SceneBodies {
        val last = ownDrawn
        if (last != null && last.scene === drawn && last.at == placed) return last.found
        val made = session.placedAhead(session.seenAs, drawn, placed, own = true) ?: placedAgain(drawn, placed, last, place)
        if (placed != Transform.IDENTITY) meshesMoved += made.moved
        return made.also { ownDrawn = it }.found
    }

    val shown: Scene get() = ghosted

    /** What the viewport paints: [shown], and beside a failure what of the last good result it changed, faded. */
    val painted: Scene by derivedStateOf(referentialEqualityPolicy()) { session.withLastGood(shown) }

    /**
     * What is hidden and yet selected or pointed at ([revealed]), drawn see-through while it is: over
     * the drawing, never in it, since what a selection holds is found from the drawing.
     */
    internal val ghosts: Set<BodyId> by derivedStateOf(structuralEqualityPolicy()) { revealed().bodies }

    // The drawing's scene with [ghosts] in it; the drawing's own where there are none.
    private val ghosted: Scene by derivedStateOf(referentialEqualityPolicy()) {
        val base = drawing
        val drawn = ghosts
        // Each body asked after by its id's text: as a body's id, every body of every part was boxed to ask.
        val ids = drawn.mapTo(HashSet(drawn.size)) { it.value }
        if (drawn.isEmpty()) {
            base.scene
        } else {
            // Each where it stands: the part opened's with its own, another part's with the others, the view's frame
            // carrying them ([Scene.afterSeen]).
            val (theirs, own) = base.every.filter { it.id in ids }.partition { ofAnotherPart(it.id) }
            val scene = base.scene
            Scene(
                scene.own + own,
                if (theirs.isEmpty()) scene.after else SceneBodies(scene.after.bodies + theirs),
                scene.afterSeen,
                scene.aside,
            )
        }
    }

    // Each assembly's bodies as last found, with its parts' bodies they were found from, in order ([bodiesIn]). Read and
    // written on the window's thread alone; an entry an assembly.
    internal val assemblyBodies = HashMap<AssemblyId, Pair<List<Set<BodyId>>, Set<BodyId>>>()

    /**
     * [PartView.reaches] for the view as it is now, read once: asking it of every face of a scene reads nothing more of
     * the session or the view per face.
     */
    internal fun reacher(): PicksReach {
        // Where parts collide is drawn to be seen, not picked; in an assembly, only its own parts are.
        if (!inPart) {
            val within = assembly?.let { id -> session.document.partsWithin(id).mapTo(HashSet()) { it.id } }
            val drawing = drawing
            return PicksReach.ofBodies(listOf(session.seenAs, within)) { body ->
                !colliding(body) && (within == null || drawing.partOf(body) in within)
            }
        }
        val (drawing, part, editing) = Triple(drawing, session.part, editing)
        // A context reaches every body its feature could take where it is, for a click to add it or take it away
        // (report 285): an operation's targets, a blend's edges, faces and volumes, a repeat's source.
        val open = operation
        val bodies = open?.let { session.evaluation.featureBodies[it] }.orEmpty().keys
        val takes = open == null || session.definitionOf(open)?.let(::takesBodies) == true
        // What is in the element edited, found once, not for each face.
        val inside = editing?.let(part::within)
        val ofBody = { body: String ->
            when {
                drawing.ofAnother(body) -> false
                toolOf(body) != null || BodyId(body) in bodies -> true
                !takes -> false
                else -> true.takeIf { inside == null }
            }
        }
        val answers = listOf(open, bodies.toSet(), takes, inside?.let { Composed(part) }, inside)
        return PicksReach(ofBody, answers) { face ->
            part.featureOrNull(makerOf(face))?.element.let { it != null && it in inside.orEmpty() }
        }
    }

    /** Whether the tool open is being ended by [Session.leaveTool], so what ending it does does not end it again. */
    internal var leavingTool = false

    /**
     * What the pointer is on in the viewport, found by the same pick a click there makes, and lit as that click would
     * pick it: looked at whole, a face lights its part, an edge or a vertex itself. Null off the model.
     */
    var hovering: Pick? by mutableStateOf(null)

    /** What the pointer is on in a panel, lit in the viewport as a face under the pointer is. */
    var pointing: Selection? by mutableStateOf(null)

    /**
     * Whether the volumes the tool open acts on are drawn as they were before it, while its key is held: what it took
     * away, as a blend's edges, shows to be picked or taken out again (report 648). Off with no tool open.
     */
    var peeking: Boolean by mutableStateOf(false)

    /**
     * Whether the drawing shows the volumes under the tool open now: [peeking], in a part, with a tool open, and no drag
     * under way, where Ctrl snaps to larger steps.
     */
    val peeksUnder: Boolean get() = peeking && peekable && !session.gesturing

    /**
     * Whether there is anything to look under: a tool open in a part that acts on volumes already there, as a blend, a
     * shell or a face move does. One that makes volumes of its own, as a code block or an extrusion does, has nothing
     * under it but what it makes, and Ctrl held never hides what is being edited.
     */
    val peekable: Boolean get() = inPart && operation?.let { open -> session.evaluation.bodies.keys.none { it.creator == open } } == true

    /** What is being renamed in place, in its row in the elements panel; null where nothing is. */
    var renaming: Selection? by mutableStateOf(null)

    /** Whether Unlink's list of the selection's links is open, to pick which to cut. */
    var choosingLink: Boolean by mutableStateOf(false)

    /** A view to turn to, which the viewport eases towards and then lets go of. */
    var turning: Vec3? by mutableStateOf(null)

    /** Where the view turning puts its right, straight up or down: an open sketch's x axis; null to keep its own. */
    var turningRight: Vec3? by mutableStateOf(null)

    /** A handle clicked: the next click on the model brings its size to what it picks; null while nothing waits. */
    var reaching: Reaching? by mutableStateOf(null)

    /**
     * A feature waiting for a flat face: the next click on one runs an extrusion up to that face's plane, or has a mirror
     * reflect in it; or, where [replacingFace] names a face it reads that is gone, reads the face clicked instead.
     */
    var pickingFace: FeatureId?
        get() = pickingFaceNow
        set(feature) {
            pickingFaceNow = feature
            replacingFace = null
            replacingLink = null
            pickingAxisOf = null
        }

    private var pickingFaceNow: FeatureId? by mutableStateOf(null)

    /**
     * A pattern or a mirror of parts, by name, waiting for the click that gives it its line or plane, as a feature's
     * waits in [pickingFace]: a flat face to mirror in or repeat square to, a round face to repeat round, a straight
     * edge to repeat along.
     */
    internal var pickingPattern: PartPattern? by mutableStateOf(null)
    val pickingForParts: String? get() = pickingPattern?.name

    /**
     * The face, gone, that the feature waiting for a face reads, to be replaced by the face clicked; null otherwise. Set
     * after [pickingFace], which clears it.
     */
    var replacingFace: FaceReference? by mutableStateOf(null)

    /**
     * The face, gone, that the feature waiting for a face is linked to, to be linked to the face clicked instead; null
     * otherwise. Set after [pickingFace], which clears it.
     */
    var replacingLink: FaceLink? by mutableStateOf(null)

    /**
     * Of a feature waiting in [pickingFace] for the axis of one of the face rotations it holds, which one: the next click
     * on a straight edge, a round face or a construction line sets that rotation's axis. Set after [pickingFace], which
     * clears it.
     */
    var pickingAxisOf: Int? by mutableStateOf(null)

    /** Of a code feature waiting for a face, the face input the face picked binds. */
    var pickingInput: String? by mutableStateOf(null)

    /** A field waiting for curves picked in the view, any sketch's: a sweep's or a pattern's path. */
    var pickingCurves: CurvePicking? by mutableStateOf(null)

    /** The feature made last, until the command that made it ends and opens it as a tool ([openMadeAsTool]). */
    internal var lastMade: FeatureId? = null

    /** How many edits there were to undo before the feature made last: where Cancel takes the history back to. */
    internal var madeFrom: Int? = null

    /** What moves the faces a Move face open as a tool moves, which applying it sets ([Pulling]). */
    internal var pulling: Pulling? = null

    /** The region of a selected sketch under the pointer, lit as what a click picks (report 633). */
    var regionHovered: Input.Region? by mutableStateOf(null)

    /** The point of a selected sketch under the pointer, lit as what a click picks, in place of the region it is in. */
    var sketchPointHovered: SketchPointAt? by mutableStateOf(null)

    /** The handle being held, and the size it sets now, while it is: shown heads-up and drawn as a dimension. */
    var dragging: LiveDrag? by mutableStateOf(null)

    /** The arrow an extrusion just started is held by, no button pressed, until its distance is set; null for none. */
    internal var startingHold: StartingHold? by mutableStateOf(null)

    /** What a held move handle is snapped onto now, while it is: marked as what it is on. */
    var draggedOnto: SnapTarget? by mutableStateOf(null)

    /** The move tool, while it is open: what it moves and the move it is making. */
    var tool: MoveTool? by mutableStateOf(null)

    /** The cut tool, while it is open: what it cuts, and with what. */
    var cut: CutTool? by mutableStateOf(null)

    /** A construction way open as an operation, while one is: what it takes from the picks and what it shows. */
    var construct: ConstructTool? by mutableStateOf(null)

    /** A tool chosen before its picks, while it waits for them. */
    var waiting: WaitingTool? by mutableStateOf(null)

    /** The document's images as it is looked at whole, and the scene they were found with ([assemblyImages]). */
    internal var imagesAround: Pair<Scene, Map<FeatureId, DatumGeometry>>? = null

    // Where construction geometry showed when the handle held now was pressed.
    private var reachHeld: DatumReach? = null

    /**
     * Where construction geometry shows ([DatumReach.around] the part's model), held as it was while a handle is held,
     * so nothing a drag changes moves or grows a plane.
     */
    val datumReach: DatumReach
        get() {
            val held = reachHeld.takeIf { dragging != null }
            if (held != null) return held
            // Worked out once a scene, however often the window draws it.
            val scene = session.scene
            reachFor?.takeIf { it.first === scene }?.let { return it.second }
            // From the meshes' boxes, kept with each mesh: a moved body's is its source's, moved, never measured again.
            return DatumReach.around(boundsOf(scene)).also {
                reachHeld = it
                reachFor = scene to it
            }
        }

    // The box about every body's, in one pass over them: a box made for each body joined would be thousands made.
    private fun boundsOf(scene: Scene): Aabb? {
        val low = DoubleArray(3) { Double.POSITIVE_INFINITY }
        val high = DoubleArray(3) { Double.NEGATIVE_INFINITY }
        var any = false
        for (body in scene.bodies) {
            val box = body.box ?: continue
            any = true
            low[0] = minOf(low[0], box.minX)
            low[1] = minOf(low[1], box.minY)
            low[2] = minOf(low[2], box.minZ)
            high[0] = maxOf(high[0], box.maxX)
            high[1] = maxOf(high[1], box.maxY)
            high[2] = maxOf(high[2], box.maxZ)
        }
        return if (any) Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2])) else null
    }

    // The reach worked out last, with the scene it was worked out for.
    private var reachFor: Pair<Scene, DatumReach>? = null

    /** The faces an open edit context lights as last worked out, with the scene, part, evaluation and context. */
    internal var contextLast: Pair<List<Any?>, List<FaceKey>>? = null

    /** The faces each selection lights, worked out for the scene and part as they are. */
    internal val highlighted = HighlightedFaces()

    /** Where each element and volume of the part worked in stands, found once a document and its parameters. */
    internal val placesKept = PlacesKept()

    /** The box about what a selection picks as last worked out, with what it was worked out for: see `pickedBounds`. */
    internal var boundsLast: Pair<Triple<Scene, Part, Selection>, Aabb?>? = null

    /** The moves that set picked faces' own sizes, found once a scene: see `spanMoveOf`. */
    internal val spanMoves = SpanMoves()

    /** The bodies before the face moves picked faces' handles show, kept: see [BeforeMoves]. */
    internal val beforeMoves = BeforeMoves()

    /** How far the faces picked can be pressed or pulled, worked out once for the bodies as they are. */
    internal val faceReach = FaceReach({ selection }) { work, done -> session.evaluations.runAside(work, done) }

    /** How far the faces picked go before a fillet or chamfer made after them fails: see [BlendStops]. */
    internal val blendStops = BlendStops { session.evaluations }

    /** What the moves of the faces picked keep from one to the next, made ready aside before a drag asks for them. */
    internal val faceMovesReady = FaceMovesReady({ selection }, { overHandle != null || dragging != null }) { work, done ->
        session.evaluations.runAside(work, done)
    }

    /**
     * The net volume of what is picked, as the inspector reads it: worked out where the selection or what it measures
     * changed, never again for each frame the view turns (regression case 628).
     */
    internal val netVolume: NetVolume? by derivedStateOf { session.netVolume() }

    /** The areas and centroids of the faces picked, each measured aside. */
    internal val faceMeasures = FaceMeasures { work, done -> session.evaluations.runAside(work, done) }

    /** The handle the pointer is on, by its name, lit whole and taking a press before the model; null while none is. */
    var overHandle: String? by mutableStateOf(null)

    /** The size open for typing on the model, by its label; null while none is, and then nothing just made is open. */
    var editingSize: String?
        get() = editingSizeNow
        set(value) {
            if (value == null) {
                opening = null
                if (editingSizeNow != null) sketch.closeSize()
            }
            editingSizeNow = value
        }
    private var editingSizeNow: String? by mutableStateOf(null)

    /** The value what was just made is made around, open for typing until it is taken or let go; null while none is. */
    var opening: Opening? by mutableStateOf(null)

    /** What in the inspector is to take the keys, until it has; null while nothing is. */
    var focusing: InspectorFocus? by mutableStateOf(null)

    /** Why what was just made was not kept, said until the next pick (report 308); null while nothing was refused. */
    var refused: Problem? by mutableStateOf(null)

    /** The links made by snapping an edit just let go, said until the next pick: a move never lets one go unsaid. */
    var letGo: List<SnapLink> by mutableStateOf(emptyList())

    /** Whether the face picked alone shows the rings that tilt it, Rotate asked for it; until the next pick. */
    var faceRings: Boolean by mutableStateOf(false)

    /** The axis picked for the face's rings to rotate it about, while they show; null for the face's own two axes. */
    var faceAxis: RotationAxis? by mutableStateOf(null)

    /** A delete that waits to be told what to do with what builds on what it deletes (report 652), until answered or moot. */
    var deleteOffer: DeleteOffer? by mutableStateOf(null)

    /** What locked an edit just tried to change, which the heads-up place offers to unlock, until answered. */
    var unlockOffer: Unlocking? by mutableStateOf(null)

    /** Whether the Parameters button showed the inspector with nothing picked, until the next pick. */
    var parametersShown: Boolean by mutableStateOf(false)

    /** The volume whose code is open in a larger editor over the view, in place of its panel. */
    var codeOpen: FeatureId? by mutableStateOf(null)

    /** The joint a part let go near another part's matching face offers, until it is answered or the next pick. */
    var jointOffer: Joint? by mutableStateOf(null)

    /** How many joint offers were asked for: one worked out aside is shown only if none was asked since. */
    internal var jointAsked = 0

    /** The files held over the document, and what letting them go would do; null while none are. */
    internal var carried: CarriedFiles? by mutableStateOf(null)

    /** Where the model's view stands in the window, as a place files are let go of at is told. */
    internal var modelAt: Offset = Offset.Zero

    /** Where a picture let go of at a place in the view, or put there without one, would lie ([imagePlaceAt]), while the view shows. */
    internal var placesImage: ((Picture, Offset?) -> ImagePlace?)? = null

    /** What a part being dragged says in the heads-up place, and the note under it; null while none is dragged. */
    var partDragSays: Pair<String, String>? by mutableStateOf(null)

    /** Whether a command asked the picked part's material to open in the inspector, until it has. */
    var materialAsked: Boolean by mutableStateOf(false)

    /** The joint a part being dragged has snapped to, drawn at the face it came to while the drag goes on; null otherwise. */
    var partDragSnap: Joint? by mutableStateOf(null)

    /** Whether a part dragged passes through others, rather than stopping where it runs into one. */
    var dragThrough: Boolean by mutableStateOf(false)

    /** Where the last sweep of a joint stopped short, a part running into another, in words; null where it did not. */
    var stopped: String? by mutableStateOf(null)

    /** The sketch just started on a face, which asks whether to use the face's outline until answered or drawn in. */
    var outlineOffer: FeatureId? by mutableStateOf(null)

    /** The selection groups kept under 1 to 9 (docs/ux-standards.md §7). */
    val groups = SelectionGroups()

    /** The feature whose fix is working aside, searching for a size or a reach, its button saying so until done. */
    var fixWorking: FeatureId? by mutableStateOf(null)

    /** The action the app last chose for the user, pulsed by name at the heads-up place until it fades ([announce]). */
    var announced: Announcement? by mutableStateOf(null)

    // The parts whose list to start with was dismissed.
    private var dismissedIn: Set<PartId> by mutableStateOf(emptySet())

    /** Whether the list the part being edited offers to start with, while it is empty, was dismissed. */
    var startDismissed: Boolean
        get() = session.active in dismissedIn
        set(dismissed) {
            dismissedIn = if (dismissed) dismissedIn + session.active else dismissedIn - session.active
        }

    internal val underHeld = UnderHeld()

    /** The list of what lies under a press held still. */
    val held: HeldPress get() = underHeld.list

    /** What lies under a press held still, listed for picking one through the others; null while no list is open. */
    val through: Through? get() = underHeld.through

    /** Where the pointer is over the viewport, in its pixels; null while it is elsewhere. */
    var pointer: Offset? by mutableStateOf(null)

    /** When the handles of a selected volume or element show: always, near the pointer, or never. */
    var handleShow: HandleShow by mutableStateOf(HandleShow.NEAR)

    /** Whether what is selected shows through what is in front of it. */
    var selectionThrough: Boolean by mutableStateOf(true)

    /** How the edges between faces that meet smoothly are drawn. */
    var tangentEdges: TangentEdges by mutableStateOf(TangentEdges.VISIBLE)

    /**
     * Whether a click on an edge in a tool that picks edges picks the edges it runs on into smoothly with it ("Select
     * tangent edges"): a way of picking, read as the click comes, never part of the document nor an edit to undo.
     */
    var selectTangentEdges: Boolean by mutableStateOf(false)

    /** How the model's picture is smoothed. */
    var smoothing: Smoothing by mutableStateOf(Smoothing.FAST)

    /** Whether the grid on the XY plane is enabled. */
    var grid: Boolean by mutableStateOf(true)

    // Views share the preference and check their own projection only when drawing.
    internal var gridOnlyInOrtho: State<Boolean>? by mutableStateOf(null)
    internal var gridDynamic: State<Boolean>? by mutableStateOf(null)
    internal var gridStrength: State<Float>? by mutableStateOf(null)

    /** How strongly the grid shows, 0 (none) to 1 (solid); [GridLook.OPACITY] at first. */
    val gridOpacity: Float get() = gridStrength?.value ?: GridLook.OPACITY

    /** Whether the grid shows only round the parts, rather than falling off from under the camera. */
    internal val gridRoundParts: Boolean get() = gridDynamic?.value != false
    private val gridInProjection: Boolean get() = gridOnlyInOrtho?.value != true || camera.orthographic
    internal val gridVisible: Boolean get() = grid && gridInProjection && GridLook.strong(gridOpacity) > 0f

    /** Whether what glows spreads its light round it (bloom). */
    var bloom: Boolean by mutableStateOf(true)

    /** The grey black materials scatter light as ([dittocad.viewport.Look.blackLevel]). */
    var blackLevel: Float by mutableStateOf(BLACK_LEVEL)

    /** What the view turns about. */
    var orbitAbout: OrbitAbout by mutableStateOf(OrbitAbout.SELECTION)

    /** Which sizes a picked face shows where no definition drives them. */
    var faceSizes: FaceSizes by mutableStateOf(FaceSizes.OVERALL)

    /** The parameter asked for, by a name in a value: its row in the inspector takes the keyboard, then lets go of this. */
    var goingTo: String? by mutableStateOf(null)

    /** The sketch being edited in place, and what is happening in it; opening one, or picking in it, is a step. */
    val sketch = SketchMode { steps.taking { } }

    /** Where the user has been, to step back and forward through. */
    val steps = Steps()

    /**
     * The last places the user has been, oldest first: the part, the element and the operation being edited, the sketch
     * open, and what was picked there and in it. Each action of theirs that moves them is a step; it is no undo, since
     * nothing in the document changes.
     */
    inner class Steps internal constructor() {
        private var visits: List<Visit> by mutableStateOf(listOf(here()))

        // The visit the user is at.
        private var at: Int by mutableStateOf(0)

        // How deep the actions now under way run: only the outermost records where it leaves the user.
        private var acting = 0

        val canGoBack: Boolean get() = at > 0
        val canGoForward: Boolean get() = at < visits.lastIndex

        /** Goes back to where the user was before, leaving out what an edit has taken away since. */
        fun back() = goTo(at - 1)

        /** Goes forward to where the user went next, leaving out what an edit has taken away since. */
        fun forward() = goTo(at + 1)

        /** Runs [action], and records where it leaves the user as one step, however many steps it takes inside. */
        internal fun taking(action: () -> Unit) {
            acting++
            try {
                action()
            } finally {
                acting--
            }
            if (acting > 0) return
            val now = here()
            if (now == visits[at]) return
            visits = (visits.take(at + 1) + now).takeLast(HISTORY_STEPS)
            at = visits.lastIndex
        }

        private fun goTo(index: Int) {
            val visit = visits.getOrNull(index) ?: return
            at = index
            acting++
            try {
                go(visit)
            } finally {
                acting--
            }
        }

        private fun go(visit: Visit) {
            // The camera is kept in the world's frame: the view going to the part's frame keeps every point on its pixel
            // and the world's vertical up (report 655), and no other part moves for it.
            if (visit.part in session.document.partsById) session.active = visit.part
            inPart = visit.inPart
            editing = visit.editing
            operation = visit.operation
            reaching = null
            sketch.open(visit.sketch)
            selection = visit.selection
            follow()
            val drawn = sketchOf(session, sketch.feature)
            val solved = sketch.feature?.let { session.evaluation.sketches[it] }
            if (drawn != null) sketch.picked = visit.sketchPicks.filter { it.isIn(drawn, solved) }
        }

        private fun here() = Visit(inPart, session.seenAs, editing, operation, sketch.feature, sketch.picked, selection)
    }

    // The face last clicked on each part picked whole by it, while the document is looked at whole: a joint's faces.
    private var wholeFaces: Map<PartId, FaceKey> = emptyMap()

    /** The face clicked on each part picked whole by one, the document looked at whole: what a joint of them joins. */
    val wholeFacesPicked: Map<PartId, FaceKey> get() = wholeFaces

    // The face last clicked to pick its part whole: of the one part picked, where one is.
    val wholeFace: FaceKey? get() = (selection as? Selection.Part)?.id?.let(wholeFaces::get)

    /**
     * Picks [key], or with [adding] adds it to what is picked, faces, edges and vertices together, or takes it out; null
     * picks nothing. While the document is looked at as a whole, it picks the part [key] is of; added to parts picked
     * whole, it adds that part or takes it out: what is picked keeps its level (regression case 625).
     */
    fun select(key: FaceKey?, adding: Boolean = false) = steps.taking {
        refused = null
        letGo = emptyList()
        faceRings = false
        faceAxis = null
        jointOffer = null
        parametersShown = false
        val now = selection.picks
        selection = when {
            key == null -> if (adding) selection else Selection.Empty
            !inPart && adding && partsIn(selection) != null -> partsToggled(checkNotNull(partsIn(selection)), key)
            !inPart && adding && selection is Selection.Faces -> picked(if (key in now.faces) now.faces - key else now.faces + key)
            !inPart -> Selection.Part(drawing.partOf(key.body)).also { wholeFaces = mapOf(it.id to key) }
            adding -> addedFace(key)
            else -> Selection.Faces(listOf(key))
        }
        session.retargetTool()
    }

    // [parts] picked whole with the part face [key] is of added, or taken out where it was there: one part alone where
    // one is left, several as rows.
    private fun partsToggled(parts: List<PartId>, key: FaceKey): Selection {
        val part = drawing.partOf(key.body)
        val next = if (part in parts) parts - part else parts + part
        wholeFaces = if (part in parts) wholeFaces - part else wholeFaces + (part to key)
        return when (next.size) {
            0 -> Selection.Empty
            1 -> Selection.Part(next.single())
            else -> Selection.Rows(next.map(Selection::Part))
        }
    }

    // What is picked with face [key] clicked with Ctrl: added, or taken out where it was there; beside a volume picked,
    // kept with it, as the face to mirror it in.
    private fun addedFace(key: FaceKey): Selection {
        fun toggled(held: Selection.Mixed) =
            picked(if (key in held.faces) held.faces - key else held.faces + key, held.edges, held.vertices, held.datums)
        if (session.volumeHeld(selection) != null) return session.besideVolume(selection, ::toggled)
        session.besideProfiles(selection, ::toggled)?.let { return it }
        return toggled(selection.picks.copy(datums = session.pickedDatums()))
    }

    fun select(picked: Selection) = steps.taking {
        opening = null
        focusing = null
        refused = null
        letGo = emptyList()
        faceRings = false
        faceAxis = null
        jointOffer = null
        parametersShown = false
        selection = if (session.awaitsSketches) session.visiblePicks(picked) else picked
        session.retargetTool()
        session.measurePicked()
    }

    /**
     * Opens [element] for editing in place, or [operation]'s own context in it, or with null goes back to the part; what
     * is opened is what is selected (regression case 327). A sketch open is the innermost edit context, so going to any other
     * closes it.
     */
    fun enter(element: ElementId?, operation: FeatureId? = null) = steps.taking {
        // The tool open ends first, applied or cancelled, before the context changes under it (report 590).
        session.leaveTool()
        sketch.open(null)
        // An instance holds nothing of its own: going into it goes into its source, where an edit of it is made.
        editing = element?.let { session.part.sourceOf(it) }
        this.operation = operation
        peeking = false
        selection = opened()
        pointing = null
    }

    /** Opens [part] for editing, or with null goes to the document as a whole; nothing stays picked, and no sketch open. */
    fun enterPart(part: PartId?) = steps.taking {
        session.leaveTool()
        // The camera is kept in the world's frame: the view going to the part's frame keeps every point on its pixel and
        // the world's vertical up (report 655), and no other part moves for it.
        part?.takeIf { id -> id in session.document.partsById }?.let { session.active = it }
        inPart = part != null
        // A part opened from outside the assembly open leaves it; one in it keeps it, to come back to.
        if (part != null && assembly?.let { it in session.document.assembliesHolding(part) } != true) assemblyOpen = null
        sketch.open(null)
        reaching = null
        enter(null)
    }

    /** Hides or shows all [shown] holds. */
    fun setHidden(shown: Showing, hide: Boolean) {
        session.hiding = if (hide) {
            hiding.copy(bodies = hidden + shown.bodies, datums = hiddenDatums + shown.placed)
        } else {
            hiding.copy(bodies = hidden - shown.bodies, datums = hiddenDatums - shown.placed)
        }
        if (hide) {
            val kept = selection.without(shown)
            selection = if (session.awaitsSketches) session.visiblePicks(kept) else kept
        }
    }

    /**
     * Shows only what [shown] holds, hiding every other body and construction geometry, until isolating stops; isolating
     * what is isolated already stops it.
     */
    fun isolate(shown: Showing) {
        if (isIsolated(shown)) return stopIsolating()
        val others = othersThan(shown)
        session.hiding = Hiding(others.bodies, others.placed, hiding.beforeIsolating ?: hiding)
        selection = selection.without(others)
    }

    /** Whether anything is hidden. */
    val hidesAny: Boolean get() = hidden.isNotEmpty() || hiddenDatums.isNotEmpty()

    fun showAll() {
        session.hiding = Hiding()
    }

    /**
     * The bodies [picked] touches: those of the picked faces, the picked body, or those a picked feature made or changed.
     * Bodies picked whole, or a part's or an assembly's, are the drawn bodies themselves, no face of them listed: the
     * action bar asks after them each time the drawing changes, and a large part picked listed every face of it then.
     */
    fun bodiesOf(picked: Selection): Set<BodyId> {
        // Those of [ids] drawn, each looked up in the scene: the scene's every body asked whose it is, for a part picked
        // in the RC buggy, at each of the action bar's questions of a pick.
        fun drawn(ids: Iterable<BodyId>): Set<BodyId> = shown.let { scene -> ids.filterTo(HashSet()) { scene.body(it.value) != null } }
        return when (picked) {
            is Selection.Body -> drawn(listOf(picked.id))
            is Selection.Bodies -> drawn(picked.ids)
            is Selection.Part -> drawn(drawing.bodiesOf(picked.id))
            is Selection.Assembly -> drawing.let { now -> drawn(session.document.partsWithin(picked.id).flatMap { now.bodiesOf(it.id) }) }
            else -> highlighted.bodiesOf(highlightedFaces(session, picked))
        }
    }

    /** Lets go of what an edit took away: hidden bodies and picked faces, bodies and features that are gone. */
    internal fun follow() {
        if (editing?.let { open -> open !in session.part.elementsById } == true) editing = null
        if (operation?.let { open -> open !in session.part.featurePlaces } == true) operation = null
        if (sketch.feature?.let { open -> open !in session.part.featurePlaces } == true) sketch.open(null)
        val scene = shown
        // Every body drawn, looked up and never listed: something hidden or picked by body asks at each step of a drag.
        val drawn = drawing
        val bodies = DrawnIds(drawn.parts)
        if (hiding != Hiding()) hiding = hiding.within(bodies, session.evaluation.let { it.datums.keys + it.sketches.keys })
        selection = stillThere(selection, scene, bodies)
        // Groups set in the context open follow what it draws, hidden bodies kept; one whose context is gone is the part's.
        val part = session.part
        groups.rehome(session.active) { (_, inElement, inOperation) ->
            (inElement == null || inElement in part.elementsById) && (inOperation == null || inOperation in part.featurePlaces)
        }
        groups.follow(session.active, context) { stillThere(it, drawn.whole, bodies) }
        findGroups()
        pointing = null
    }

    /** The edit context open now, which selection groups set in it are found in ([SelectionGroup.setIn]). */
    internal val context: EditContext get() = EditContext(inPart, editing, operation)

    // [picked] as an edit left it: picks found again in [scene], and anything else kept where it is still there.
    private fun stillThere(picked: Selection, scene: Scene, bodies: Set<BodyId>): Selection = when (picked) {
        // Found in what the viewport looks up picks in for this scene, made once and kept: never made again for this.
        is Selection.Mixed -> foundAgain(picked.copy(datums = picked.datums.filter { it in session.evaluation.datums }), scene) {
            picks.pickablesOf(scene)
        }
        is Selection.Faces, is Selection.Edges, is Selection.Vertices ->
            foundAgain(picked, scene) { picks.pickablesOf(scene) }
        is Selection.Body -> if (picked.id in bodies) picked else Selection.Empty
        is Selection.Bodies -> picked.ids.filter { it in bodies }.let { kept ->
            when (kept.size) {
                0 -> Selection.Empty
                picked.ids.size -> picked
                else -> Selection.Bodies(kept)
            }
        }
        is Selection.Feature -> if (picked.id in session.part.featurePlaces) picked else Selection.Empty
        is Selection.Regions -> session.regionsStillThere(picked)
        is Selection.SketchedPoints -> session.sketchedPointsStillThere(picked)
        is Selection.Element -> if (picked.id in session.part.elementsById) picked else Selection.Empty
        is Selection.Part -> if (picked.id in session.document.partsById) picked else Selection.Empty
        is Selection.Assembly -> if (picked.id in session.document.assembliesById) picked else Selection.Empty
        // A volume's row with faces, edges or vertices picked beside it keeps those found again.
        is Selection.Rows -> if (session.volumeHeld(picked) != null || session.profileRows(picked).isNotEmpty()) {
            rowsOf(picked.rows.map { stillThere(it, scene, bodies) }.filter { it != Selection.Empty })
        } else {
            session.stillThere(picked)
        }
        Selection.Empty -> picked
    }

    // Picked faces, edges and corners hidden can be picked no more, so they are let go; a volume, a feature, an element or
    // a part hidden stays selected, so the hide key, pressed again, shows it (report 264).
    private fun Selection.without(gone: Showing): Selection = when (this) {
        is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> picks.let { now ->
            fun kept(key: String) = BodyId(key) !in gone.bodies
            picked(
                now.faces.filter { kept(it.body) },
                now.edges.filter { kept(it.body) },
                now.vertices.filter { kept(it.body) },
                now.datums.filter { it !in gone.datums },
            )
        }
        else -> this
    }
}

/** Where the user is: the part and what in it is being edited, what is picked, and the sketch open and what is picked in it. */
private data class Visit(
    val inPart: Boolean,
    val part: PartId,
    val editing: ElementId?,
    val operation: FeatureId?,
    val sketch: FeatureId?,
    val sketchPicks: List<SketchItem>,
    val selection: Selection,
)

/** Whether this item is still in [sketch], as [solved] finds its regions. */
private fun SketchItem.isIn(sketch: SketchDefinition, solved: SolvedSketch?): Boolean = when (this) {
    is SketchItem.Point -> id in sketch.pointsById
    is SketchItem.Curve -> id in sketch.curvesById
    is SketchItem.Constraint -> index < sketch.constraints.size
    is SketchItem.Region -> solved?.let { regionsOf(it).any { region -> region.name == name } } == true
    is SketchItem.Text -> id in sketch.textsById
}

/** How many places back the user can step: enough to undo a run of mistaken picks, few enough to hold no stale model. */
private const val HISTORY_STEPS = 50

/**
 * What the viewport draws: the [scene] painted, [every] body before the hidden are left out, and the part each body of a
 * part other than [active], the one being edited, is of, by its id in the scene.
 */
class Drawing internal constructor(
    val scene: Scene,
    /** What is drawn of the parts, hidden or not, no tool volume with it. */
    internal val parts: Scene,
    private val others: OthersSorted,
    internal val active: PartId,
    /** The tool volume of an operation shown: painted see-through, and picked like any body. */
    val tools: List<SceneBody> = emptyList(),
    /** [scene] with the hidden bodies in it as well. */
    val whole: Scene = scene,
) {
    /** Every part's bodies, hidden or not. */
    val every: List<SceneBody> get() = parts.bodies

    /** The bodies of the part being edited, hidden or not. */
    internal val own: List<SceneBody> get() = parts.own

    /** [own], as found, alone. */
    internal val ownAlone: Scene by lazy { Scene(parts.found, SceneBodies.NONE) }

    /** Whether the body [body] of the scene is painted see-through: a tool volume. */
    fun seeThrough(body: String): Boolean = body in toolIds

    internal val toolIds: Set<String> by lazy { tools.mapTo(HashSet()) { it.id } }

    /** The part the body [body] of the scene is of. */
    fun partOf(body: String): PartId {
        bodiesAsked++
        return others.ofBody[body] ?: active
    }

    /** Whether the body [body] of the scene is of a part other than the one being edited. */
    fun ofAnother(body: String): Boolean = body in others.ofBody

    // The bodies of the part being edited, found once: every part's row asks for its own on each step of a drag or an edit.
    private val ownBodies: Set<BodyId> by lazy { own.mapTo(HashSet(own.size)) { BodyId(it.id) } }

    /** The bodies of [part], hidden or not. */
    fun bodiesOf(part: PartId): Set<BodyId> = if (part == active) ownBodies else others.byPart[part].orEmpty()

    companion object {
        /** How many bodies have been asked whose part they are ([partOf]): work, counted and never timed. */
        var bodiesAsked = 0L
            private set
    }
}

/** A part other than the one being edited, the [scene] of its result, and its [bodies] as drawn. */
internal class TheirBodies(val part: PartId, val scene: Scene, val bodies: List<SceneBody>)

/** Which part each body of [theirs] is of, by the body's id, and each part's bodies. */
internal class OthersSorted private constructor(private val bodies: Map<String, PartId>, private val parts: Map<PartId, Set<BodyId>>) {
    constructor(theirs: List<TheirBodies>) : this(HashMap(), HashMap()) {
        val bodies = bodies as HashMap
        val parts = parts as HashMap
        theirs.forEach { their ->
            their.bodies.forEach { bodies[it.id] = their.part }
            parts[their.part] = bodiesOf(their)
        }
    }

    val ofBody: Map<String, PartId> get() = bodies
    val byPart: Map<PartId, Set<BodyId>> get() = parts

    /**
     * These with each part of [changed] sorted again from its bodies as they were to those it has now: the rest as they
     * are, the maps edited for those parts alone ([edited]). Copied whole, they held the window's thread at each step of
     * a chamfer of the RC buggy's dragged, every body of its 642 parts copied (2026-11-27).
     */
    fun with(changed: List<Pair<TheirBodies, TheirBodies>>): OthersSorted {
        val byBody = LinkedHashMap<String, PartId?>()
        val byItsPart = LinkedHashMap<PartId, Set<BodyId>?>()
        changed.forEach { (was, now) ->
            was.bodies.forEach { byBody[it.id] = null }
            now.bodies.forEach { byBody[it.id] = now.part }
            byItsPart[now.part] = bodiesOf(now)
        }
        return OthersSorted(bodies.edited(byBody), parts.edited(byItsPart))
    }

    companion object {
        /** How many bodies have been sorted by their part: work, counted and never timed. */
        var bodiesSorted = 0L
            private set

        private fun bodiesOf(their: TheirBodies): Set<BodyId> =
            their.bodies.mapTo(HashSet(their.bodies.size)) { BodyId(it.id) }.also { bodiesSorted += their.bodies.size }
    }
}

/**
 * Whether [definition] takes what it acts on from the bodies around it: an operation's targets, a blend's, shell's or
 * draft's edges and faces, a repeat's source.
 */
private fun takesBodies(definition: FeatureDefinition): Boolean =
    definition.targets != null || facesOf(definition) != null || definition is PatternFeature ||
        definition is MirrorFeature

/**
 * Whether [face] can be picked: any face of any part while the document is looked at whole, else one of the tool volume
 * drawn or one made in what is being edited: in an operation's context, what the operation changed.
 */
fun PartView.reaches(face: FaceKey): Boolean = reacher()(face)

/** The operation whose tool volume the body [body] of the scene is, or null for any other body. */
fun toolOf(body: String): FeatureId? = body.takeIf { it.startsWith(Session.TOOL) }?.let { FeatureId(it.removePrefix(Session.TOOL)) }

/**
 * Whether [feature] opens in an edit context of its own: any feature that made or changed a volume in the last
 * evaluation, an extrusion as a cut; not a sketch, a construction or a feature that failed.
 */
fun Session.hasContext(feature: FeatureId): Boolean = evaluation.featureBodies[feature].orEmpty().isNotEmpty() ||
    // One that failed made nothing, and opens all the same, to be put right (report 637).
    evaluation.outcomes[feature] is FeatureOutcome.Failed

// Between a part's id and its body's in the ids of the bodies of parts not being edited.
internal const val PART_MARK = ":"

/**
 * Part [part]'s volumes as [result] made them, drawn among the other parts where [placed] puts them, each under an id of
 * its own, in the part's colour: each its solid's one volume and mesh read through the placement ([SceneBody.placement]),
 * none copied for the place; [moved] told of each placed so.
 */
internal fun placedAmongOthers(part: PartId, result: Session.PartResult, placed: Transform, moved: () -> Unit = {}): List<SceneBody> =
    result.scene.bodies.map(result.painting::outsideContext).map {
        val id = "$OTHER_PART${part.value}$PART_MARK${it.id}"
        val placement = it.placement?.let(placed::after) ?: placed.takeUnless { at -> at == Transform.IDENTITY }
        if (placement != null) moved()
        SceneBody(id, it.body, it.mesh, it.color, it.faceColors, it.finish, it.faceFinishes, it.shown, placement, it.own)
    }

// What the id of each body of a part not being edited starts with.
internal const val OTHER_PART = "part:"

/**
 * Whether the scene body [body] is of a part other than the one being edited. Feature and element ids are a part's own,
 * so the same id names features of other parts too (every imported part's first is F1): whatever finds faces or bodies
 * by the feature or element that made them asks this first, or it acts on every part in the document (regression case 571).
 */
fun ofAnotherPart(body: String): Boolean = body.startsWith(OTHER_PART)

/**
 * Frames the model, its first evaluation come, unless the view has been turned, moved or zoomed since it opened, upright
 * as the world stands; how it projects, as the settings applied when the tab opened say, is kept.
 */
internal fun PartView.framedOnce() {
    val untouched = worldCamera.let {
        it.target == openedOn.target && it.distance == openedOn.distance && it.yaw == openedOn.yaw && it.pitch == openedOn.pitch
    }
    if (!untouched) return
    // In the frame the model is drawn in as read now, never through the view's own derived frame: a view opens here as
    // it is made.
    val bounds = session.everyPartsBounds() ?: return
    val frame = session.viewFrame()
    cameras.changed { world ->
        Camera.framing(bounds).keepingSettingsOf(world).let { it.copy(target = frame.point(it.target), turn = Transform.IDENTITY) }
    }
}

/**
 * What every part of the document takes up, each placed as it is seen from the active one: what the view draws, so an
 * assembly opened is framed whole, not by one of its parts (Wabeco, 2026-11-16).
 */
internal fun Session.everyPartsBounds(): Aabb? = seenNow().let { seen ->
    // As the engine found them with the parts' placing, where the view stands as it placed them; else found here.
    evaluated.framing?.takeIf { it.first == seen }?.let { return it.second.value }
    boundsSeen(document.parts.associate { it.id to resultOf(it.id) }, joined().placements, seen)
}

/**
 * What [parts] take up, each where [placements] put it, seen as [seen] sees them: where the view stands found once, not
 * once a part, and each part's box moved by its middle and half-widths, no corner of it made (the RC buggy's 642
 * parts', 2.5 MB on the window's thread as it opened, 2026-11-19). Where a part is placed so in [placed] its placing is
 * taken from there, and no box is made but the one returned: each edit of one part of the buggy worked out where every
 * part stands again, and made boxes for each (2026-11-20).
 */
internal fun boundsSeen(
    parts: Map<PartId, Session.PartResult>,
    placements: Map<PartId, Transform>,
    seen: SeenFrom,
    placed: Map<PartId, PlacedAhead> = emptyMap(),
): Aabb? {
    val (frame, seenAs, active) = seen
    // The other parts stand where the assembly places them; seen from the view's frame, they are carried from there.
    val from = othersSeenFrom(frame)
    val own = ownPlacedFrom(frame, placements[seenAs])
    val all = BoxesReach()
    // Gone through by the ids as the maps hold them, boxed: a part's id taken out of an entry and looked up by was boxed
    // again for each lookup, for every part of a large file at each edit of one (PERF-28).
    val placedBy: Map<out Any, PlacedAhead> = placed
    val placementsBy: Map<out Any, Transform> = placements
    val partsBy: Map<out Any, Session.PartResult> = parts
    val opened: Any = active
    for (entry in partsBy.entries) {
        val part = entry.key
        val result = entry.value
        val bounds = result.bounds ?: continue
        val move = when {
            part == opened -> own
            else -> (placedBy[part]?.takeIf { it.scene === result.scene && !it.own }?.at ?: placementsBy[part] ?: Transform.IDENTITY)
                .let { at -> from?.after(at) ?: at }
        }
        all.take(bounds, move)
    }
    return all.box()
}

/** How far boxes taken reach, each moved, kept as numbers: no point or box made for each. */
private class BoxesReach {
    private val low = DoubleArray(AXES) { Double.POSITIVE_INFINITY }
    private val high = DoubleArray(AXES) { Double.NEGATIVE_INFINITY }
    private var any = false

    private val middle = DoubleArray(AXES)
    private val half = DoubleArray(AXES)

    /** [bounds]' contents moved by [move], bounded again about the moved middle, as far as its half-widths reach. */
    fun take(bounds: Aabb, move: Transform) {
        any = true
        val (bottom, top) = bounds
        if (move == Transform.IDENTITY) {
            low[0] = min(low[0], bottom.x)
            low[1] = min(low[1], bottom.y)
            low[2] = min(low[2], bottom.z)
            high[0] = max(high[0], top.x)
            high[1] = max(high[1], top.y)
            high[2] = max(high[2], top.z)
            return
        }
        middle[0] = (bottom.x + top.x) * HALF
        middle[1] = (bottom.y + top.y) * HALF
        middle[2] = (bottom.z + top.z) * HALF
        half[0] = (top.x - bottom.x) * HALF
        half[1] = (top.y - bottom.y) * HALF
        half[2] = (top.z - bottom.z) * HALF
        reach(0, move.row0, move.translation.x)
        reach(1, move.row1, move.translation.y)
        reach(2, move.row2, move.translation.z)
    }

    private fun reach(axis: Int, row: Vec3, shift: Double) {
        val centre = row.x * middle[0] + row.y * middle[1] + row.z * middle[2] + shift
        val out = abs(row.x) * half[0] + abs(row.y) * half[1] + abs(row.z) * half[2]
        low[axis] = min(low[axis], centre - out)
        high[axis] = max(high[axis], centre + out)
    }

    fun box(): Aabb? = if (any) Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2])) else null
}

// A box's axes.
private const val AXES = 3

// Half a box's width, from its middle.
private const val HALF = 0.5

/**
 * The feature that made [face], as [makerOf] finds it from the face's name, among the features of the part being edited;
 * for a face of another part, an id no feature of it has, since that part's features share its ids (regression case 571).
 */
fun makerOf(face: FaceKey): FeatureId = if (ofAnotherPart(face.body)) FeatureId(face.body) else makerOf(face.name)

/**
 * Turns the view to look from [direction] in the world's axes, as the view cube shows them and the grid lies: Top looks
 * down the world's vertical, whatever frame the model is drawn in.
 */
fun PartView.turnToWorlds(direction: Vec3) {
    turningRight = null
    turning = camera.fromWorld(direction)
}
