// It keeps the scenes of solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.input.TextFieldValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.drawing.DrawingEvaluator
import dittocad.drawing.DrawnDrawing
import dittocad.drawing.SheetLayout
import dittocad.exchange.sheet.SheetPicture
import dittocad.kernel.check.areaMoments
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.PlacedSolid
import dittocad.kernel.topology.SolidIndex
import dittocad.kernel.topology.letGoOfReads
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DrawingId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.LockedThing
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.boardChange
import dittocad.model.document.importChanged
import dittocad.model.document.keepingImportValues
import dittocad.model.document.lockedChanged
import dittocad.model.document.lockedLinked
import dittocad.model.document.lockedPartChanged
import dittocad.model.document.parametersAbove
import dittocad.model.document.partFound
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.EditedList
import dittocad.model.evaluation.EditedMap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.HeldPieces
import dittocad.model.evaluation.MIRROR_IMAGE
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.PlacedPartBoxes
import dittocad.model.evaluation.PreviewRefits
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetChange
import dittocad.model.evaluation.TargetsBefore
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.eachChangedSince
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.followingRegions
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.leadSharedWith
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.placedBounds
import dittocad.model.evaluation.solvedAs
import dittocad.model.evaluation.sourceOf
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.PrintMeshes
import dittocad.numbers.Message
import dittocad.numbers.Notation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.eachChangedSince
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.TimeSource

/** Makes [next], a new state of the part being edited, part of the document, as one edit that can be undone. */
fun Session.change(next: Part) = changeDocument(document.updatingPart(active) { next })

/**
 * Replaces this session's document with [next] read afresh from disk (after a Git branch switch, pull, discard or
 * revert), preserving camera framing and resetting dirty and undo state to match disk.
 */
fun Session.reloadFromDisk(next: Document, nextTitle: String, nextPlace: String?) {
    leaveTool()
    val normalized = (if (next.parts.isEmpty()) next.addingPart(Session.firstPartName(next)).first else next).copy(groups = emptyList())
    history = emptyList<Pair<Document, Hiding>>() to emptyList()
    made = null
    making = null
    linkOffer = null
    drafts.clear()
    view.groups.load(next.groups)
    view.select(Selection.Empty)
    markSaved(nextTitle, nextPlace, normalized)
    asOpened = normalized
}

/**
 * One open document and what the user is doing with it: its parts, each evaluated on its own with the document's
 * parameters in scope, and the one being edited, [part]. Every edit makes a new document and evaluates the parts it
 * changed, and can be undone; how the document is looked at and what is picked is its [view]. A document opened from or
 * saved to a file the platform can find again keeps that file's [place]. Edits are evaluated by [evaluations], off the
 * UI thread where the platform has a way: the document changes at once, and the last result stays shown until the
 * edit's own comes. The state is Compose state, so whatever reads it redraws when it changes, whoever changed it.
 */
@OptIn(ExperimentalAtomicApi::class)
class Session(
    document: Document,
    title: String,
    place: String? = null,
    internal val evaluations: Evaluations = EvaluateNow,
    opening: OpenStart? = null,
    /** An evaluator that read the document's files as the document was read: their solids are this one's, none read again. */
    read: Evaluator? = null,
    refits: PreviewRefits? = DragRefits(),
) {
    /** A document of [part] alone. */
    constructor(part: Part, title: String, place: String? = null, evaluations: Evaluations = EvaluateNow) :
        this(Document.of(part), title, place, evaluations)

    /**
     * The language the document's code features are written in, as the window asks it, on the window's thread: whether
     * a script converts, its inputs, a control written anew. It runs one script at a time, so the engine has its own,
     * [engineScripts]: a script the window ran while the engine ran another failed both (reports 481, 486).
     */
    val scripts = KotlinScripts()

    /** The same language, as the engine runs it, on the engine's thread only. */
    internal val engineScripts = KotlinScripts()

    /** This document's evaluations: a later one supersedes only this document's earlier ones, never another's. */
    private val ownRuns = evaluations.ofOneDocument()

    /** Whether the selected feature converts, last asked: kept while what it reads stands. */
    internal val conversions = ConversionAnswers()
    private val previews = refits?.let(::GestureRefits)
    internal val evaluator = Evaluator(
        scripts = engineScripts,
        tasks = SideBySide,
        traces = featureTraces,
        previews = previews,
    ).also { read?.lendFiles(it, document) }

    // What makes each part's result, its volumes meshed, and the drawings, for an evaluation.
    private val engine = PartsMaking(this)

    /** The drawings open in a tab: each evaluation makes them again from their parts, the others waiting till one opens, which makes it at once. */
    var drawingsShown: Set<DrawingId> = emptySet()
        set(shown) {
            val opening = !field.containsAll(shown)
            field = shown
            if (opening) show(document)
        }

    /** Bodies meshed, and features computed, over the session's life: what an edit, or no edit, costs, counted. */
    internal var bodiesMeshed = 0

    /** Of [bodiesMeshed], those meshed side by side as the document opened, before its parts were made. */
    internal var bodiesMeshedAhead = 0
        internal set

    /** Of [bodiesMeshedAhead], the solids let go of what meshing read of them as each was meshed: all but the open part's. */
    internal var solidsLetGoAhead = 0

    /** How many times a part was evaluated anew, its result not kept: the work an edit costs, counted (performance). */
    internal var partsEvaluated = 0

    /** How many parts evaluations went over to find which an edit reaches, every part where it was not found so: work, counted. */
    internal var partsGoneOver = 0

    /** How many pairs of parts searches for collisions asked the kernel about, each search's once it ends: work, counted. */
    internal var collisionPairsAsked = 0

    /** How many parts searches for collisions held against the others' boxes to find their pairs, each search's once it ends. */
    internal var collisionPartsHeld = 0

    /** How many parts searches for collisions went over to tell how many of their bodies have no mesh yet: work, counted. */
    internal var collisionPartsTallied = 0

    /** How many steps of drags in an open sketch were solved on the UI thread, ahead of the engine. */
    internal var sketchSteps = 0
        internal set
    internal val featuresComputed: Int get() = evaluator.computations

    /** Where on the model each element that failed, or was refused, was found at work ([workOf]). */
    internal val works = Works()

    /** How the rows of the level open stand to the one selected, as last worked out ([relations]). */
    internal val related = Related()

    /** Each level's rows as the elements panel lists them, for the part as it is ([Listings]). */
    internal val listings = Listings()

    internal val filesRead: Int get() = evaluator.filesRead

    // There is no element outside a part: a document without one gets an empty part to work in.
    // The selection groups it was saved with are kept by the view, found again in the model once it is made.
    private val opened = (if (document.parts.isEmpty()) document.addingPart(firstPartName(document)).first else document)
        .copy(groups = emptyList())

    var document: Document by mutableStateOf(opened)
        private set
    var title: String by mutableStateOf(title)
        private set
    var place: String? by mutableStateOf(place)
        private set
    private var saved: Document by mutableStateOf(opened)

    /** The part edits of a part change: the one being edited, or the one last edited while the document is looked at whole. */
    private var editedPart: PartId by mutableStateOf(opened.parts.first().id)

    /**
     * The part opened, which the view is seen from: an instance where one is opened, edited in place where it stands,
     * every edit made on its source.
     */
    var seenAs: PartId by mutableStateOf(opened.parts.first().id)
        private set

    /** The part being edited: a linked instance's source where an instance is opened, since an edit of either is made on it. */
    var active: PartId
        get() = editedPart
        internal set(part) {
            seenAs = part
            editedPart = document.sourceOf(part)
        }

    /** The part being edited, or the one last edited while the document is looked at as a whole. */
    val part: Part get() = document.partsById[active] ?: document.parts.first()

    /** Whether the document has changed since it was opened or last saved; undoing back to that state counts as unchanged. */
    val dirty: Boolean get() = document != saved || view.groups.changed

    /** The document as it was last saved, or opened: what a recovery reopens it from, the edits since made one step. */
    val savedDocument: Document get() = saved

    // A part not evaluated yet, as one just added is until its result comes: nothing in it is known.
    internal val unevaluated by lazy { PartResult(Part(), emptyList(), Evaluator().evaluate(Part()), Scene(emptyList())) }

    // Nothing is known until the first evaluation comes, which, as every other, runs where [evaluations] runs it: a large
    // file opens in a tab at once, its model coming when it is meshed, the window never waiting for it.
    // Taken by the window only: in from the engine, or placed anew for where the view is to stand ([placeAside]).
    internal var evaluated: Evaluated by mutableStateOf(Evaluated(emptyMap(), Duration.ZERO))

    // Each part's last result in which nothing failed, kept with the result each evaluation brings.
    private var lastGood: Map<PartId, PartResult> by mutableStateOf(emptyMap())

    // The results [lastGood] was last kept from.
    private var lastGoodFrom: Map<PartId, PartResult>? = null

    // The failures last found in results, with the results and the part being edited they were found for ([failedOf]).
    internal var failedKept: FailedKept? = null

    /**
     * The bodies of [part] as they stood when nothing in it last failed, while something in it fails now; null while
     * nothing does, or nothing has held yet.
     */
    internal val lastGoodScene: Scene? get() = lastGood[active]?.takeIf { it !== resultOf(active) }?.scene

    /** Where the parts collide, as last found beside the engine; null before it is, or with one part. */
    internal var colliding: Colliding? by mutableStateOf(null)

    /** The search for collisions under way or left for [searchCollisions], if any: a later one stands for it. */
    internal var collisionSearch: Colliding.Search? = null

    /** The search for the largest size of a fillet or chamfer that failed, begun as its failure showed ([searchSizeAhead]). */
    internal var sizeAhead: SizeAhead? = null

    /** How the document is meshed to print, as the settings say; null where nothing prints. */
    internal var printSettings: () -> MeshSettings? = { null }

    /** Its volumes meshed to print, made ahead as it comes to rest ([meshForPrintAhead]) and by each print. */
    internal var printMeshes: PrintMeshes = PrintMeshes()

    /** The size each fillet or chamfer last built at, as it was shown ([keepBuiltSizes]). */
    internal var builtSizes: Map<FeatureId, Double> = emptyMap()

    /**
     * The search ended whose collisions left unmeasured are measured one at a time, the least work first, while nothing
     * else runs: no edit worked out, no drag, no search ([Colliding.Search.measuringAll]).
     */
    internal var collisionMeasuring: Colliding.Search? = null

    // The search or measuring whose next piece is behind now, if any, and what tells the search's progress: a piece that
    // came back while an edit was worked out or a drag was under way is not handed on, and [resumeBehind] hands it on
    // where that ended with no edit to search again for.
    internal var behindOut: Colliding.Search? = null
    internal var searchTold: CollisionSearchTold? = null

    // Whether the search and the measuring are held where they stand, the piece out let come back ([holdBehind]).
    internal var behindHeld = false

    /** What evaluating [part] found. */
    val evaluation: Evaluation get() = resultOf(active).evaluation

    /** The bodies of [part], as the viewport draws them. */
    val scene: Scene get() = resultOf(active).scene

    /** How long evaluating the parts the last edit changed and meshing their bodies took. */
    val evaluationTime: Duration get() = evaluated.time

    /** Whether the document's latest edit is still being evaluated; [evaluation] is the one before it until then. */
    var evaluating: Boolean by mutableStateOf(false)
        private set

    /** Whether what is being evaluated is where an edit was taken back to: there is no edit to cancel then. */
    private var takingBack: Boolean by mutableStateOf(false)

    /** Whether an edit still being worked out can be taken back, its working out stopped. */
    val canStop: Boolean get() = evaluating && !takingBack && loading == null && gestureStart == null && canUndo

    // The number of the latest edit: a result for an earlier one is never shown.
    private var revision = 0
    private var gesture = 0

    // A released preview feeds only the drawing until its replacement arrives.
    private var releasedPreview: Evaluated? by mutableStateOf(null)
    internal val forDrawing: Evaluated get() = releasedPreview ?: evaluated

    internal val drawnResult: PartResult get() = forDrawing.resultOf(active) ?: unevaluated

    private var beforePreview: Evaluated? = null
    private val lastFull: Evaluated get() = beforePreview ?: evaluated
    private val latestStep = AtomicInt(0)
    private val startedPause = AtomicInt(0)
    private var pause: Showing? = null

    // The document as it was when a drag began: everything the drag changes is one edit, undone at once. What holds
    // its answer while a drag is under way, as the action bar does, asks again when it begins and when it ends.
    private var gestureStart: Document? by mutableStateOf(null)

    /** Whether a sketch's regions apart from each other, swept together, go on as a derived volume each. */
    var splitsRegions: Boolean by mutableStateOf(false)

    /**
     * Whether the parts' overlaps are looked for at all, as the settings say ([Modelling.checksCollisions]): switched
     * off, the search under way stops and nothing is warned of; on, it looks again.
     */
    var checksCollisions: Boolean = true
        set(checked) {
            if (field == checked) return
            field = checked
            findCollisions(document)
        }

    /** Whether code volumes offer their top-level vals' values as controls, as well as their parameters'. */
    var offerValues: Boolean by mutableStateOf(true)

    /** Whether a snap links what it moved to what it was snapped to, as the settings say. */
    var snapLinkChoice: SnapLinkChoice = OwnSnapLinkChoice()

    /** A link the last snap could make, asked about until it is answered or the document is edited again. */
    var linkOffer: SnapLink? by mutableStateOf(null)

    // How many times running links made by snapping have moved what they hold since the last edit: bounded, so links
    // that chase each other stop.
    private var follows = 0

    /** Code typed into a code volume's editor and not run yet: kept while the selection moves, until it is run. */
    val drafts = mutableStateMapOf<FeatureId, CodeDraft>()

    /** Whether a drag that changes the document is under way. */
    internal val gesturing: Boolean get() = gestureStart != null

    // The document as it was when a tool was opened, and when the drag under way in it began: what the tool changes is
    // one edit, made when it is applied, and nothing at all when it is cancelled.
    private var toolStart: Document? = null
    private var dragInTool: Document? = null

    /** Whether a tool is open, its changes shown but not yet one edit. */
    internal val inTool: Boolean get() = toolStart != null

    /**
     * The open tool's edit: what changes the document from when it is opened is shown as it goes, and becomes one edit
     * when it is applied, or is taken back whole when it is cancelled. A drag in it is part of it.
     */
    val toolEdit = ToolEdit()

    /** The volumes measured for what is selected, aside, kept for the bodies they were measured on. */
    val volumes = VolumeMeasures { work, done -> evaluations.runAside(work, done) }

    internal val clearance = PartClearance(evaluations)
    internal val dragOverlap = DragOverlap(this)

    inner class ToolEdit {
        /** Opens a tool: from here on, what changes the document is the tool's. */
        fun open() {
            check(toolStart == null) { "a tool is open already" }
            gesture++
            gestureStart = document
            toolStart = document
        }

        /** Makes all the open tool changed one edit that can be undone, [said] so where its documents alone tell less. */
        fun apply(said: String? = null) {
            val start = toolStart ?: return
            toolStart = null
            dragInTool = null
            endGesture()
            if (said != null && document != start) saidSteps = saidSteps.filter { it.inHistory() } + SaidStep(start, document, said)
        }

        /** Puts the document back as it was when the tool was opened, the tool still open: what it did is to be done again. */
        fun restart() {
            toolStart?.takeIf { it != document }?.let(::show)
        }

        /** Takes back all the open tool changed, as if it had never been opened. */
        fun cancel() {
            val start = toolStart ?: return
            toolStart = null
            dragInTool = null
            gestureStart = null
            releasedPreview = null
            typed.forget()
            if (start != document) show(start) else settle()
            resumeBehind()
        }
    }

    // Whether the drag under way was taken back by undo or redo: what it would still change, until it is let go, is not
    // made (report 576: a drag going on after Ctrl+Z wrote the undone pull back as a step of its own).
    private var dragDropped = false

    /** Starts a drag that changes the document as it goes; [endGesture] makes all it changed one edit. */
    fun beginGesture() {
        leavePreview()
        gesture++
        dragDropped = false
        gestureBuilt = resultOf(active).holds
        if (toolStart != null) dragInTool = document else gestureStart = document
    }

    /** Takes back the drag under way, where one is, as if it had never begun; whether one was. */
    private fun dropDrag(): Boolean {
        val start = gestureStart ?: return false
        dragOverlap.clear()
        gestureBuilt = false
        gestureStart = null
        // An arrow held from the start of its tool has no button to let go: nothing of it is still to come.
        dragDropped = view.startingHold == null
        releasedPreview = null
        view.dragging = null
        view.startingHold = null
        if (start != document) show(start) else settle()
        resumeBehind()
        return true
    }

    /**
     * The part as last made where it built, during a drag that began on a part that built, or as it is made now: what a
     * step reads where things stand, so a step past where the part builds leaves the next one nothing missing to read.
     */
    internal val madeFrom: PartResult get() {
        val now = lastFull.resultOf(active) ?: unevaluated
        if (!gestureBuilt || now.holds) return now
        return lastGood[active] ?: now
    }

    // Whether the part built as the drag under way began.
    private var gestureBuilt = false

    /** The document as the drag under way began, or as it is where none is. */
    val gestureFrom: Document get() = (if (toolStart != null) dragInTool else gestureStart) ?: document

    /** Puts the document back as it was when the drag began, the drag still under way: it has come back where it started. */
    fun backToGestureStart() {
        val start = (if (toolStart != null) dragInTool else gestureStart) ?: return
        releasedPreview = null
        leavePreview()
        if (start != document) show(start)
    }

    /** What makes several edits one step to undo ([asOneStep]). */
    val oneStep = OneStep()

    /** Makes the edits a block makes one step to undo. */
    inner class OneStep {
        /**
         * Runs [block], every edit it makes one step to undo: an action on several things picked, done to each in
         * turn, is undone whole, as it was done.
         */
        fun <T> of(block: () -> T): T {
            val newest = past.lastOrNull()
            val result = block()
            val depth = past.indexOfLast { it === newest } + 1
            if (newest != null && depth == 0) return result
            if (past.size > depth + 1) past = past.take(depth + 1)
            // One after another they may come back to where they began: then they are no edit.
            dropIfNothing(depth)
            return result
        }

        /** Makes every edit since there were [from] to undo one step, as a tool's work applied is. */
        internal fun since(from: Int) {
            if (past.size > from + 1) past = past.take(from + 1)
            dropIfNothing(from)
        }

        /** Forgets the steps past the first [depth] where the document stands as it did before them: together they changed nothing. */
        internal fun dropIfNothing(depth: Int) {
            val began = past.getOrNull(depth) ?: return
            if (began.document == document && began.hiding == view.hiding) forgetPast(depth)
        }
    }

    /** Ends the drag [beginGesture] started: what it changed becomes one edit that can be undone, or part of the open tool. */
    fun endGesture() {
        if (beforePreview != null) releasedPreview = evaluated
        leavePreview()
        dragOverlap.clear()
        dragDropped = false
        gestureBuilt = false
        if (toolStart != null) {
            dragInTool = null
            if (previews != null && passing) {
                gesture++
                if (pause?.takenOver() != true) show(document, resting = true)
            }
            return
        }
        val start = gestureStart ?: return
        gestureStart = null
        if (document != start) step(Step(start, view.hiding))
        settle()
        resumeBehind()
    }

    /** What a value box opened on the model takes live, until it closes: one edit, or none. */
    val typed = TypedEdit()

    /** What a value box opened on the model takes live, from [begin] to [end]: one edit to undo, or, cancelled, none. */
    inner class TypedEdit {
        // Where the box began: the document, the newest step undo had, and what redo had.
        private var from: Triple<Document, Step?, List<Step>>? = null

        fun begin() {
            from = Triple(document, past.lastOrNull(), future)
        }

        internal fun beginSize() {
            val added = view.addedDimension
            view.addedDimension = null
            if (added != null && past.lastOrNull() === added) {
                val redo = cleared?.takeIf { it.first === added }?.second ?: future
                from = Triple(added.document, past.getOrNull(past.lastIndex - 1), redo)
            } else {
                begin()
            }
        }

        /**
         * Goes back to the document as the box opened, where a value it takes is the whole of what the box does rather
         * than a step past the last: a turn typed is taken live as 9, then as 90, and turns 90 from where it began, not
         * 90 more. The history is left as it stands; [end] makes it all one edit.
         */
        fun back() {
            val (start, _, _) = from ?: return
            if (start != document) show(start)
        }

        /** Forgets it, as a tool cancelled with the box has taken back all itself. */
        internal fun forget() {
            from = null
        }

        /**
         * The box closed: [kept], all it took is one edit to undo; not (Escape), the document goes back to how it was as
         * the box opened, nothing left to undo or redo.
         */
        fun end(kept: Boolean) {
            val (start, newest, redo) = from ?: return
            from = null
            // Undone past where it began while it was open: what is left is the history's own.
            val depth = past.indexOfLast { it === newest } + 1
            if (newest != null && depth == 0) return
            val began = past.getOrNull(depth)
            past = past.take(depth) + listOfNotNull(began?.takeIf { kept && start != document })
            if (kept && start != document) return
            future = redo
            if (!kept) releasedPreview = null
            if (start != document) show(start)
        }
    }

    // Whether the document as it is was last evaluated as a step of a drag: cuts may be out of their order, collisions as before it.
    private var passing = false

    /** Evaluates the document again where a step of a drag evaluated it last: every cut in its place, the collisions found. */
    private fun settle() {
        if (passing && pause?.takenOver() != true) show(document)
    }

    val view = PartView(this).also { it.groups.load(document.groups) }

    // Read by a value typed live, which Escape takes back out of the history (ValueEdit.kt).
    internal var past: List<Step> by mutableStateOf(emptyList())
        private set
    private var future: List<Step> by mutableStateOf(emptyList())

    // The last step that left nothing to redo, with what there was: a step that turns out to have changed nothing, or is
    // taken back as if never made, gives it back.
    private var cleared: Pair<Step, List<Step>>? = null

    /** Adds [from], where the document stood before an edit, to what undo goes back to: nothing is left to redo. */
    private fun step(from: Step) {
        if (future.isNotEmpty()) cleared = from to future
        past = (past + from).takeLast(HISTORY)
        future = emptyList()
    }

    /** Takes the steps past the first [depth] out of the history, as if never made: what there was to redo before them is again. */
    private fun forgetPast(depth: Int) {
        val gone = past.drop(depth)
        past = past.take(depth)
        val (step, redo) = cleared ?: return
        if (gone.none { it === step }) return
        future = redo
        cleared = null
    }

    /** The history to undo, oldest first, and to redo, next first: each step a document and what was hidden in it. */
    internal var history: Pair<List<Pair<Document, Hiding>>, List<Pair<Document, Hiding>>>
        get() = past.map { it.document to it.hiding } to future.map { it.document to it.hiding }
        set(next) {
            past = next.first.map { (document, hiding) -> Step(document, hiding) }
            future = next.second.map { (document, hiding) -> Step(document, hiding) }
        }

    // Where undo goes back to: the document, and what was hidden in it.
    private val here: Step get() = Step(document, view.hiding)

    /**
     * How far opening the document has come while its first evaluation runs, its volumes made and then meshed, counted;
     * null once it is shown. A large file shows it is under way at once, never a silent window.
     */
    var loading: Loading? by mutableStateOf(null)
        internal set

    /** The edges just imported that are nearly Fillets, until the user says what becomes of them; no part of the document. */
    var nearFillets: NearFillets? by mutableStateOf(null)

    /** What counts [loading] across all the parts as they mesh, while the document opens. */
    internal var openCount: OpenCount? = null

    /**
     * Why the latest evaluation gave no result, a fault having stopped it; null once one does. The model stands as it
     * was before, and the window waits on nothing: what was being made is not kept, as any making that fails.
     */
    internal var stopping: Problem? by mutableStateOf(null)
        private set

    /**
     * The part's failures ([failures]), worked out again only where what they are made from changed: a pick changes
     * none of it, and working them out, their fixes and their names written, was a third of a pick on the motor encoder.
     */
    internal val failing: List<Failure> by derivedStateOf {
        failuresWorkedOut++
        failures()
    }

    /** The handles the selection shows, found once for what is selected and made, however the view turns. */
    internal val handlesKept = HandlesKept(this)

    /** The sizes the selection shows on the model, found once for what is selected and made, however the view turns. */
    internal val sizesKept = SizesKept(this)

    /** How many times the part's failures were worked out: work, counted. */
    internal var failuresWorkedOut = 0
        private set

    /**
     * For each part, what its features acted on before edits elsewhere changed it: a cut a moved block now meets, or meets
     * no more, though nobody edited the cut. Its row says so.
     */
    internal var targetsBefore: Map<PartId, TargetsBefore> by mutableStateOf(emptyMap())
        private set

    /** Who is told of each edit that makes something newly fail. */
    val newFailures = NewFailures()

    init {
        val asked = ++revision
        evaluating = true
        loading = Loading(meshed = 0, of = null)
        openCount = OpenCount(opened.partsMade())
        val shown = Units.shown
        val seen = seenNow()
        val queued = TimeSource.Monotonic.markNow()
        var began = Duration.ZERO
        var finished = Duration.ZERO
        val work = {
            began = queued.elapsedNow()
            val evaluated = engine.evaluate(opened, previous = null, emptySet(), shown, dragging = false)
            evaluated.placedFrom(seen).also { finished = queued.elapsedNow() }
        }
        ownRuns.run(work) { ended ->
            ended.fold({
                placedForNow(it) { placed ->
                    val waits = Waits(began, queued.elapsedNow() - finished)
                    openedCame(asked, placed, opening?.let { open -> waits to open })
                }
            }) { if (asked == revision) stopped(it) }
        }
    }

    /** How long an opening's evaluation [waited] for the engine, and how long its result took to be [handed] to the window. */
    private class Waits(val waited: Duration, val handed: Duration)

    /**
     * The evaluation of the document opened, asked for as edit [asked] as [opening] began, come: taken in, unless a later
     * one stands for it.
     */
    private fun openedCame(asked: Int, result: Evaluated, opening: Pair<Waits, OpenStart>?) {
        if (asked != revision) return
        opening?.let { (waits, open) ->
            val volumes = result.parts.values.distinct().sumOf { it.meshes.byBody.size }
            val meshed = result.time - result.making
            open.done(OpenTime(open.name, open.read, result.making, meshed, volumes, open.asked.elapsedNow(), waits.waited, waits.handed))
        }
        evaluated = result
        lastGood = heldGood(result.parts, lastGood, lastGoodFrom)
        lastGoodFrom = result.parts
        // What fails as the document opens is where edits are measured from: none of it is new.
        newFailures.seen(opened, failedOf(result))
        findCollisions(opened)
        evaluating = false
        meshForPrintAhead(opened)
        loading = null
        openCount = null
        // An assembly, parts held by joints, opens looked at whole, every part's faces to pick, as other systems open one.
        val held = opened.joints.isNotEmpty() || opened.assemblies.isNotEmpty() || opened.places.isNotEmpty()
        if (opened.parts.size > 1 && held) view.enterPart(null)
        view.findGroups()
        view.framedOnce()
        // A file from an older version is made as it was, as part of opening it: nothing to undo, nothing to save.
        upgradeOnOpen()
    }

    /**
     * The document as a feature was just made, the value it is made around open for typing: that value typed is one
     * edit with the making. Null once anything else changed.
     */
    internal var made: Document? = null

    /**
     * What was just made, by the document it was made into, and what was picked before it: until anything else changes,
     * a making that fails is not kept (report 308).
     */
    internal var making: JustMade? = null

    /** What was applied as it was made while its evaluation was still to come: not kept where it changed nothing ([droppedMaking]). */
    internal var applied: AppliedMaking? = null

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /**
     * What undoing would undo, the next first, each in a few words; as many as a list of them shows. Worked out once for
     * each history, however often the window draws them.
     */
    val undoSteps: List<String>
        get() = worded().first.asReversed().take(STEPS_LISTED)

    /** What redoing would redo, the next first, each in a few words; as many as a list of them shows. */
    val redoSteps: List<String>
        get() = worded().second.take(STEPS_LISTED)

    /** Every step undo would undo, the oldest first, and every step redo would redo, the next first, each in a few words. */
    internal val stepsWorded: Pair<List<String>, List<String>>
        get() = worded()

    /**
     * How many steps were done when the document was last saved, counted as [historyLength] counts them: the state saved,
     * found among those undo and redo go to; -1 where none of them is it.
     */
    internal val savedDepth: Int
        get() = when {
            document == saved -> past.size
            else -> past.indexOfLast { it.document == saved }.takeIf { it >= 0 }
                ?: future.indexOfLast { it.document == saved }.takeIf { it >= 0 }?.let { past.size + future.size - it }
                ?: -1
        }

    // The edits a tool names itself, each by the documents it went between: undone or redone it is named the same.
    private var saidSteps = emptyList<SaidStep>()

    private class SaidStep(val from: Document, val to: Document, val said: String)

    private fun SaidStep.inHistory() = past.any { it.document === from } || future.any { it.document === to }

    private fun wordsOf(from: Step, to: Step): String =
        saidSteps.firstOrNull { it.from === from.document && it.to === to.document }?.said ?: from.changeTo(to)

    // The words worked out last, with the history they were worked out for.
    private var wordedFor: History? = null
    private var words: Pair<List<String>, List<String>> = emptyList<String>() to emptyList()

    private fun worded(): Pair<List<String>, List<String>> {
        // A drag under way is no edit yet: the history is worded as it stood when the drag began, so that each step of
        // the drag words nothing anew.
        val (before, after, now) = Triple(past, future, gestureStart?.let { Step(it, view.hiding) } ?: here)
        if (wordedFor?.isFor(before, after, now) == true) return words
        words = before.indices.map { at -> wordsOf(before[at], before.getOrNull(at + 1) ?: now) } to
            after.indices.reversed().map { at -> wordsOf(after.getOrNull(at + 1) ?: now, after[at]) }
        wordedFor = History(before, after, now)
        return words
    }

    /** Undoes the last [steps] edits; [forget]ting them, none is left to redo; [asTool], a tool's own taking back. */
    fun undo(steps: Int = 1, forget: Boolean = false, asTool: Boolean = false) {
        linkOffer = null
        // Undo first leaves a tool still open, as Escape would (docs/ux-standards.md §11), and a drag under way.
        if (!asTool && undoLeavesTool) return cancelTool()
        // A pick waited for is let go of, and the undo goes on: a pull whose handle waits is undone (report 576).
        if (waitsForPick) cancelTool()
        if (dropDrag()) return
        val count = steps.coerceAtMost(past.size).takeIf { it > 0 } ?: return
        val back = past.takeLast(count)
        if (forget) {
            forgetPast(past.size - count)
        } else {
            future = (future + here + back.drop(1).reversed()).takeLast(HISTORY)
            past = past.dropLast(count)
        }
        go(back.first())
    }

    /** Redoes the next [steps] edits undone, as many as there are at most. */
    fun redo(steps: Int = 1) {
        linkOffer = null
        // As undo does, redo first takes back a tool still open: it is never ignored.
        if (inTool) return cancelTool()
        // A pick waited for is let go of, a feature open in its context kept as it is, and the redo goes on.
        if (waitsForPick || openTool() is OpenTool.Operation) leaveTool()
        if (dropDrag()) return
        val count = steps.coerceAtMost(future.size).takeIf { it > 0 } ?: return
        val ahead = future.takeLast(count).reversed()
        past = (past + here + ahead.dropLast(1)).takeLast(HISTORY)
        future = future.dropLast(count)
        go(ahead.last())
    }

    /** How many edits there are to undo. */
    internal val historyLength: Int get() = past.size

    /**
     * How many edits there were to undo as the operation open in its own context was opened, or before it was made where
     * it opened as it was made: Cancel takes the history back there. Null while none is open.
     */
    internal var operationFrom: Int? = null

    /**
     * Whether the operation open in its own context is one being made now, opened as it was made: it has nothing yet to
     * suppress or delete, Cancel taking its making back (UX-30).
     */
    internal var operationMaking: Boolean by mutableStateOf(false)

    // What was hidden first, so the evaluation of the document lets go of what it no longer has. A handle waiting for a
    // click, and the size it opened, were the document's as it was: they go with it (report 576).
    private fun go(step: Step) {
        releasedPreview = null
        view.reaching = null
        view.editingSize = null
        view.hiding = step.hiding
        if (step.document == document) return
        // What was taken back is worked out no further.
        ownRuns.drop()
        show(step.document)
        takingBack = evaluating
    }

    /** What the view hides: each change a step undo takes back, as an edit of the document is. */
    internal var hiding: Hiding
        get() = view.hiding
        set(next) {
            if (next == view.hiding) return
            made = null
            making = null
            step(here)
            view.hiding = next
        }

    /**
     * Makes [next] the document, as one edit that can be undone; where [refreshing], its parts imported from other documents made again as those make them,
     * which no other change may do (report 516).
     */
    fun changeDocument(next: Document, refreshing: Boolean = false) = edit(next, refreshing)

    /** The drawings open in a tab as last made from their parts, and laid out on their sheets. */
    val drawingsMade: Map<DrawingId, MadeDrawing> get() = evaluated.drawings

    /**
     * What [element] of [part] looks like while it is edited in place: its own result, before the features around it act
     * on it, with every body made outside it as the part has it. Null is the part itself. With [operation], what that
     * operation changed as it left it.
     */
    fun sceneFor(element: ElementId?, operation: FeatureId? = null, under: Boolean = false): Scene {
        val result = drawnResult
        return when {
            operation != null && under -> result.underOperation.getOrPut(operation) { result.underOperation(operation, ::sceneBody) }
            operation != null -> result.inOperation.getOrPut(operation) { result.operationScene(operation) }
            element != null -> result.inPlace.getOrPut(element) { inPlace(element, result) }
            else -> result.scene
        }
    }

    /**
     * What [feature], an operation, looks like in its edit context: the bodies it made or changed as it left them, and
     * every other body as the part has it.
     */
    private fun PartResult.operationScene(feature: FeatureId): Scene {
        val own = evaluation.featureBodies[feature].orEmpty()
        val drawn = own.map { (id, volume) ->
            scene.body(id.value)?.takeIf { volume.drawnBy(it) }
                ?: sceneBody(id, volume)
        }
        // Drawn in their places in the part's scene, where each has one there: nothing of the bodies around them is found again.
        val anew = drawn.filter { scene.body(it.id) !== it }
        if (anew.isEmpty()) return scene
        scene.found.patched(anew)?.let { return Scene(it, SceneBodies.NONE) }
        val around = scene.bodies.filter { BodyId(it.id) !in own }
        return Scene(drawn + around)
    }

    // The element edited in place, each step of its edit drawn from the last.
    private val inPlace = InPlace(::sceneBody)

    private fun inPlace(element: ElementId, result: PartResult): Scene {
        val made = ElementMade(element, part, result.scene.found, result.evaluation.elementBodies[element].orEmpty())
        return Scene(inPlace.of(made), SceneBodies.NONE)
    }

    /** [volume], made with [id], as the view draws it in the part being edited: see [Painting]. */
    private fun sceneBody(id: BodyId, volume: Volume) = drawnResult.painting.sceneBody(id, volume, meshOf(volume.solid).first)

    /** The colours the part being edited is drawn in: see [Painting]. */
    internal val painting: Painting get() = resultOf(active).painting

    /**
     * Whether what was just made failed as it was made, before anything else changed: then it is not kept, as if never
     * made, nothing to redo, what was picked picked again, and why it failed said in the heads-up (report 308). A
     * value typed into it that fails is kept, the user's to fix. So too where a fault stopped its evaluation, [stopping]
     * saying why. Where what was made can be done another way ([JustMade.otherwise]) that is done, and nothing said.
     */
    internal fun refusedMaking(stopping: Problem? = null): Boolean {
        val just = making?.takeIf { it.into === document } ?: return false
        val problem = stopping
            ?: just.features.firstNotNullOfOrNull { (evaluation.outcomes[it] as? FeatureOutcome.Failed)?.problem }
            ?: return false
        // Made in its own edit context, picks still to come, it stays, failing, its tool open: a fillet's first edge alone
        // may fail where its chain would not (report 637).
        // Its failure is said where it is; cancelled, it goes with all done in its context, as any tool's work does.
        if (stopping == null && view.inContext?.feature in just.features) return false
        making = null
        made = null
        val before = past.lastOrNull() ?: return false
        forgetPast(past.size - 1)
        view.select(just.from)
        show(before.document)
        if (!just.otherwise(problem)) view.refused = problem
        return true
    }

    /** The document as it opened, set as part of opening it, as a file of an older version is made: nothing to undo or save. */
    internal var asOpened: Document
        get() = saved
        set(value) = show(value.also { saved = it })

    /** Marks [taken], by default the document as it is now, as saved, in the file [title] at [place]. */
    fun markSaved(title: String, place: String?, taken: Document = document) {
        saved = taken
        view.groups.changed = false
        this.title = title
        this.place = place
    }

    private fun edit(proposed: Document, refreshing: Boolean = false) {
        // What changes nothing is no edit, and nothing to undo; nor is what a drag taken back would still change.
        if (proposed == document || dragDropped) return
        // Whatever else changes the document, a number typed, lets go of an extrusion's arrow held from its start.
        view.startingHold?.takeUnless { it.sets }?.letGo()
        // Each part changed, with what it was: a part the edit leaves as it was is asked nothing, and each found by its
        // id at once, not by going through every part for each (a chamfer's size changed in one of the RC buggy's 642
        // parts went through them all three times a step, 2026-11-19).
        val changed = changedParts(document, proposed)
        keepBuiltSizes(proposed)
        // A locked element keeps all it holds and where it stands until it is unlocked (regression case 487).
        // Refused, it is offered to unlock at the heads-up place, as a locked parameter is: one question for every lock.
        if (keptByLock(changed, proposed)) return
        // A part imported from another document is that document's to change, but for its parameters' values (report 516).
        if (!refreshing) {
            val reason = document.boardChange(proposed) ?: changed.firstNotNullOfOrNull { (was, next) -> was.importChanged(next) }
            if (reason != null) return refuse(Problem(reason, remedy = Language.spoken.changeItInTheDocumentIt()))
        }
        val kept = if (refreshing) proposed else keepingWhatItReads(changed, proposed)
        // Every linked assembly holds what its source holds, so an edit of the source shows in each instance.
        val next = instancesFollowing(kept)
        recordEdit(proposed, next)
    }

    private fun recordEdit(proposed: Document, next: Document) {
        // Nothing of it is left once what is held stays as it was: no edit.
        if (next !== proposed && next == document) return
        linkOffer = null
        // The value typed into what was just made, before anything else changed, is part of making it.
        val valuing = made === document && view.opening?.let { valuesOnly(it.feature, next) } == true
        made = null
        making = null
        if (gestureStart == null && !valuing) {
            step(here)
        }
        show(next)
    }

    /** [proposed] with each part [changed] in it, given with what it was, keeping its imports' values, and its profiles the regions they run through. */
    private fun keepingWhatItReads(changed: List<Pair<Part, Part>>, proposed: Document): Document =
        // Found by the part it replaces, never by a map of every part.
        changed.fold(proposed) { kept, (was, next) ->
            was.keepingImportValues(next).followingRegions(was, resultOf(was.id).evaluation.parameters.inScope)
                .let { part -> if (part === next) kept else kept.updatingPart(next.id) { part } }
        }

    // The last document made to follow its instances: an edit that changes no more than what parts hold follows them as it did.
    private var followed: Document? = null

    /** [next] with every instance following its source, less the links made by snapping it overrides. */
    private fun instancesFollowing(next: Document): Document = releasing(next.followingInstances(followed)).also { followed = it }

    /** The element edited in place, whose children are shown apart, each its own piece: [apartIn]. */
    internal var shownApart: ElementId? = null
        set(open) {
            if (open == field) return
            field = open
            show(document)
        }

    /** Shows [next] and evaluates it; [links] where it is what links made by snapping moved, which no step waits on. */
    private fun show(next: Document, links: Boolean = false, resting: Boolean = false) {
        document = next
        // While what links hold is evaluated, a drag's step waits for it: the part never shows a step the links lag.
        if (following && !links && gestureStart != null) {
            held = true
            return
        }
        if (next.partFound(active) == null) active = next.parts.first().id
        // An instance opened that is no longer one, as unlinked, is edited as itself.
        if (next.partFound(seenAs) == null) seenAs = active else editedPart = next.sourceOf(seenAs)
        Showing(next, links, resting).start()
    }

    private inner class Showing(private val next: Document, links: Boolean, private val resting: Boolean) {
        private val asked = ++revision
        private val before = lastFull
        private val dragging = gestureStart != null
        private val drag = gesture.takeIf { dragging }
        private val needsFull = links || drawingsShown.isNotEmpty() || view.sketch.feature != null || toolOnly()
        private var released = false

        private fun toolOnly() = toolStart != null && dragInTool == null

        fun takenOver(): Boolean {
            if (next !== document || asked != revision || startedPause.load() != asked) return false
            released = toolStart == null
            passing = !released
            return true
        }

        fun start() {
            if (!dragging) leavePreview()
            pause = if (resting) this else null
            latestStep.store(asked)
            passing = dragging
            takingBack = false
            evaluating = true
            // While a drag goes on, the window waits for no evaluation: each frame's step is evaluated apart, its result
            // shown when it comes.
            val running: (() -> Evaluated, (Result<Evaluated>) -> Unit) -> Unit =
                if (gestureStart == null) ownRuns::run else ownRuns::runApart
            // What the engine needs of the window's state is read here, never by the engine.
            val drawn = drawingsShown
            // How sizes are written: on drawings, and the numbers the engine solves links to, as a drag here writes them.
            val shown = Units.shown
            // The faces picked, measured with the result that makes them anew: the inspector has their area as it shows them.
            val picked = view.selection.picks.faces
            // A drag in an open sketch solves the sketch here, at once, each step; what the sketch sweeps follows off this
            // thread, the newest step each time the engine is free, never holding a frame.
            val sketched = view.sketch.feature.takeIf { dragging }?.let { sketchedStep(next, before, it) }
            if (sketched != null) evaluated = sketched
            val made = next.apartIn(editedPart, shownApart)
            // The other parts placed with it as the window will draw them, from where the view stands ([placedAhead]).
            val seen = seenNow()
            // A step past where the part builds shows it as it last built, the drag having begun where it did.
            val kept = active
            val good = lastGood[kept]?.takeIf { dragging && gestureBuilt && !resting }
            val evaluating = {
                previews?.begin(drag, made, needsFull)
                val madeNow = engine.evaluate(made, before, drawn, shown, dragging && !resting)
                val visible = if (madeNow.provisional) madeNow else madeNow.keptGood(kept, good)
                visible.placedFrom(seen, before)
            }
            val measured = { evaluating().also { measurePicked(it, before, picked) } }
            running({ if (resting) atPause(measured) else measured() }, ::finished)
        }

        private fun atPause(work: () -> Evaluated): Evaluated {
            startedPause.store(asked)
            return whileStillWanted({ latestStep.load() == asked }, work)
        }

        private fun finished(ended: Result<Evaluated>) {
            if (resting && asked != revision) return
            ended.fold({ result ->
                placedForNow(result) { placed ->
                    if (placed.provisional) preview(placed) else full(Result.success(placed))
                }
            }) { full(ended) }
        }

        private fun full(result: Result<Evaluated>) {
            if (pause === this) pause = null
            if (!resting || asked == revision) evaluated(next, asked, result, dragging && !released)
        }

        // Links and the next evaluation still read the last full result.
        private fun preview(result: Evaluated) {
            if (asked <= solidShown || drag != gesture || gestureStart == null) return
            solidShown = asked
            releasedPreview = null
            if (beforePreview == null) beforePreview = evaluated
            evaluated = result
            if (asked == revision && gestureStart != null) show(next, resting = true)
        }
    }

    /**
     * The engine's evaluation of [next], asked for as edit [asked] while [dragging] or not, come: shown, unless a later
     * one stands for it; an earlier step of a drag is shown, in an open sketch under the newest step's sketch.
     */
    private fun evaluated(next: Document, asked: Int, ended: Result<Evaluated>, dragging: Boolean) {
        // A later step's solid is shown already; a drag's earlier step is shown as it comes, the pointer having always
        // moved on by then on a large file. An edit that is no drag waits for the latest.
        if (asked <= solidShown || (asked != revision && !dragging)) return
        val result = ended.getOrElse {
            if (asked == revision) stopped(it)
            release()
            return
        }
        if (asked != revision) return shown(next, asked, result, dragging)
        // The numbers the engine solved links to are written as part of the edit shown: what they hold is where it shows.
        val solved = solvedIn(next, result).also { if (document === next) document = it }
        // The links holding what the edit changed may have put it back where it stood: then it changed nothing.
        if (solved !== next && document === solved && gestureStart == null) oneStep.dropIfNothing(past.size - 1)
        if (!followsLinks(result)) shown(solved, asked, result, dragging)
    }

    /** [atRest], for a search finished where nothing runs beside the engine ([searchCollisions]) as it ends. */
    internal val comeToRest: () -> Unit = ::atRest

    /** How many times the document has come to rest: counted, for a test. */
    internal var rests = 0
        private set

    /** Comes to rest, as the search for collisions or the measuring after it ends with no edit being worked out. */
    internal val restAfterSearch: () -> Unit = ::atRest

    /**
     * Once nothing works behind the document: what the searches read of the shapes of parts not open is let go, read
     * again when a search next needs it, and the memory the work left unused is handed back. The open part's stays, as
     * dragging its faces reads it.
     */
    private fun atRest() {
        rests++
        val open = resultOf(active)
        val was = rested
        AtRest.comeToRest { use ->
            val changed: (Body?, Body?) -> Unit = { before, now ->
                if (before != null) use.left(before)
                if (now != null) use.entered(now)
            }
            open.scene.found.eachChangedSince(was?.scene ?: SceneBodies.NONE, changed)
            val evaluation = open.evaluation
            // A volume is held in use by its solid, which picks and drags read.
            val solids: (dittocad.model.evaluation.Volume?, dittocad.model.evaluation.Volume?) -> Unit = { before, now ->
                changed(before?.solid, now?.solid)
            }
            evaluation.bodies.eachChangedSince(was?.bodies.orEmpty(), solids)
            evaluation.tools.eachChangedSince(was?.tools.orEmpty(), changed)
            evaluation.featureBodies.eachChangedSince(was?.featureBodies.orEmpty()) { before, now ->
                now.orEmpty().eachChangedSince(before.orEmpty(), solids)
            }
        }
        rested = RestedUse(open.scene.found, open.evaluation.bodies, open.evaluation.tools, open.evaluation.featureBodies)
        view.picks.unloadIdle(keepOpen = view.inPart)
        handBackAtRest()
    }

    /**
     * What was in use when the document last came to rest: the open part's volumes, drawn and evaluated, what its
     * features acted with and each feature's own. A rest tells [AtRest] only what changed since.
     */
    private class RestedUse(
        val scene: SceneBodies,
        val bodies: Map<BodyId, dittocad.model.evaluation.Volume>,
        val tools: Map<FeatureId, Body>,
        val featureBodies: Map<FeatureId, Map<BodyId, dittocad.model.evaluation.Volume>>,
    )

    private var rested: RestedUse? = null

    /** Shows [result], the engine's evaluation of [next] asked for as edit [asked] while [dragging] or not. */
    private fun shown(next: Document, asked: Int, result: Evaluated, dragging: Boolean) {
        follows = 0
        solidShown = asked
        releasedPreview = null
        val previous = lastFull
        targetsBefore = targetsAfter(targetsBefore, previous, result)
        beforePreview = null
        // A solid of an earlier step of a sketch drag shows with the latest settled sketch.
        evaluated = if (asked == revision) result else result.sketchedAs(previous)
        lastGood = heldGood(result.parts, lastGood, lastGoodFrom)
        lastGoodFrom = result.parts
        // An earlier step shown while a later one is asked: what is picked is found again in what it shows, as for the
        // newest, so a face picked is the face drawn, its sizes matched on it (TEST-12).
        if (asked != revision) return view.follow()
        newFailures.seen(next, failedOf(result))
        // A drag's steps keep the collisions found before it; its end is evaluated again, and found then.
        if (!dragging) findCollisions(next)
        evaluating = false
        // An edit asked for before the opening's evaluation came stands for it: the document has opened.
        loading = null
        openCount = null
        if (!dragging) searchSizeAhead(next)
        if (!dragging) meshForPrintAhead(next)
        stopping = null
        if (!dragging && collisionSearch == null) atRest()
        if (!refusedMaking() && !droppedMaking()) {
            view.follow()
            release()
        }
        // Clicks on a sketch made as this came were held for it: they are given now, last, as they edit the document.
        view.sketch.giveHeld()
    }

    /**
     * Whether links made by snapping move what they hold in [result], which is then not shown: what they hold moves
     * first, and the part shows when it is evaluated as one (a cut linked to a plate's top took
     * frames to catch up as the top was dragged). Bounded, so links that chase each other stop.
     */
    private fun followsLinks(result: Evaluated): Boolean {
        if (follows >= document.snapLinks.size) return false
        val followed = withResult(result) { linksFollowed() } ?: return false
        follows++
        following = true
        show(followed, links = true)
        return true
    }

    /** Whether what links hold is being evaluated where they moved it: the drag's next step waits for it. */
    private var following = false

    // A step of a drag made while what links hold was being evaluated: evaluated once that is shown.
    private var held = false

    /** Ends the wait for what links hold: the step of the drag made meanwhile, where there is one, is evaluated now. */
    private fun release() {
        following = false
        if (held) {
            held = false
            show(document)
        }
    }

    // The newest edit whose solid is shown, by its revision: an earlier one's, coming later, is never shown over it.
    private var solidShown = 0

    /**
     * The part of [next] being edited as a step of a drag in its open sketch [sketch] shows it at once: the sketch solved
     * anew, on this thread, and its volumes as [before] showed them, until the engine's evaluation of the step comes. No
     * other part is looked at: the sketch is that part's.
     */
    private fun sketchedStep(next: Document, before: Evaluated, sketch: FeatureId): Evaluated? {
        val shown = before.parts[active] ?: return null
        val part = next.partFound(active) ?: return null
        val sketched = engine.sketchedAlone(next, part, sketch, shown) ?: return null
        return before.withParts(before.parts.edited(mapOf(active to sketched)))
    }

    private fun leavePreview() {
        beforePreview?.let {
            evaluated = it
            beforePreview = null
        }
    }

    private fun stopped(fault: Throwable) {
        releasedPreview = null
        leavePreview()
        evaluating = false
        loading = null
        val problem = Problem(Language.spoken.itCouldNotBeEvaluated((fault.message ?: fault::class.simpleName).toString()))
        if (!refusedMaking(problem)) stopping = problem
    }

    /**
     * Makes [next] the document as part of the last edit, undone with it: what a link made by snapping moves, and the
     * link itself.
     */
    internal var amended: Document
        get() = document
        set(next) {
            if (next != document && !keptByLock(emptyList(), next)) show(next)
        }

    /** The orders a dragged row is weighed by, those that repeat from one place to the next kept. */
    internal val placings = Placings()

    /** The parts' boxes as the last drag began, which the next one starts from ([placedBoxes]). */
    internal var keptBoxes: PlacedPartBoxes? = null

    /** The sketches' curves that can be a path as last asked for, which the next ask starts from ([pathCurves]). */
    internal var keptPathCurves: PathCurves? = null

    /** Whether each piece of the joints held as the last drag of a jointed part began, which the next one starts from. */
    internal var keptPieces: HeldPieces? = null

    /** What evaluating part [part] found, and its bodies as the viewport draws them. */
    fun resultOf(part: PartId): PartResult = evaluated.resultOf(part) ?: unevaluated

    /** The parts as the last evaluation placed them, so their joints hold; null before the first. */
    internal val placing: JointPlacing? get() = evaluated.placing

    /**
     * Finds where [made]'s parts collide, as the last evaluation made them, behind the engine ([Evaluations.runBehind]),
     * one pair of parts at a time ([Colliding.Search]): never on the interface thread, never holding up an evaluation,
     * an opening, a pick or what the window asks aside, however long the kernel's intersections take. It runs once for
     * each change of the model and then stops: a pair of two parts unchanged, standing where they stood, keeps the
     * answer it had, so an edit asks only the pairs of what it changed, and turning the view, hovering and picking ask
     * none. A later search drops this one, the pair it is in the middle of included. Where nothing runs beside the
     * engine ([Evaluations.hasBesides]), the search waits for [searchCollisions]: an opening never waits for it.
     */
    // The parts the last collision search left out ([SearchSkips]): the next is found from them.
    private var searchSkips: SearchSkips? = null

    private fun findCollisions(made: Document) {
        val parts = evaluated.parts
        // None of it where the check is off, in the settings or on the document; else its parts but those left out.
        val skips = made.takeIf { checksCollisions && !it.ignoreOverlaps }?.let { SearchSkips.of(it, searchSkips) }
        searchSkips = skips
        val placing = evaluated.placing.takeIf { skips != null && skips.searched > 1 }
        if (skips == null || placing == null) {
            dropCollisionSearch(null)
            if (skips == null || skips.searched < 2) colliding = null
            return
        }
        // The meshes the view draws: a pair whose meshes only touch is never intersected exactly (report 572).
        val meshOf = { id: PartId, body: Body -> parts[id]?.meshes?.byBody?.get(body)?.first }
        // A part left out has no volume to the search. Where one no edit changed was left out or put back, every part's
        // box is looked at again, those standing as they did kept, and every answer that still holds kept.
        val evaluationOf = { id: PartId -> parts[id]?.evaluation?.takeIf { skips.searches(id) } ?: unevaluated.evaluation }
        // From the search under way, if any, which it is dropped for; else the collisions last found.
        val search = Colliding.Search(
            made, evaluationOf, placing, colliding.takeIf { collisionSearch == null }, meshOf = meshOf, meshTolerance = CHORD_TOLERANCE,
            width = 1, onOwnThreads = true, madeFrom = parts.takeIf { !skips.moved }, previous = collisionSearch ?: collisionMeasuring,
        )
        dropCollisionSearch(search)
        collisionSearch = search
        // Where nothing runs beside the engine, the pairs are found here, and asked once something asks for them.
        if (!evaluations.hasBesides && search.done) {
            collisionSearch = null
            collisionPartsHeld += search.partsHeld
            colliding = search.found()
        }
        if (!evaluations.hasBesides) return
        val told = CollisionSearchTold()
        searchTold = told
        // Its pairs found and the first asked behind the engine, never on the window's thread; where held, once let go.
        if (!behindHeld) searchBehind(search, told)
    }

    /** The other parts' volumes the last evaluation placed as the window draws them ([placedAhead]). */
    internal val placedAhead: Map<PartId, PlacedAhead> get() = forDrawing.placedAhead

    /**
     * What evaluating [part] with the document's parameters [shared] found, and its scene, coloured from [colours] along
     * the palette; with each element's scene for editing in place made when it is first wanted: one per element at most.
     */
    class PartResult internal constructor(
        internal val part: Part,
        internal val shared: List<Parameter>,
        val evaluation: Evaluation,
        val scene: Scene,
        internal val colours: Int = 0,
        /** Each body's mesh and the meshes others are moved from, for the next evaluation to keep. */
        internal val meshes: Meshes = Meshes(emptyMap(), emptyMap()),
        /** The colours its volumes are drawn in. */
        internal val painting: Painting = Painting(part, evaluation, colours, PALETTE),
        /** How long evaluating the part took, its meshing apart. */
        internal val making: Duration = Duration.ZERO,
        /** Whether this is [part]'s mirror image, made for a part that is one. */
        internal val reflected: Boolean = false,
        /** The links that hold what [part] holds, as it was made with them: one changed makes it anew. */
        internal val links: List<SnapLink> = emptyList(),
        /** What was found of the first of its volumes, carried on from a result before it ([carriedOn]); null where none was. */
        private val lead: Lead? = null,
    ) {
        internal val solids by lazy {
            SolidIndex(evaluation.bodies.values.map { PlacedSolid(it.solidRead(), it.movedBy()) })
        }

        /** Whether all of it holds: no problem, and no feature failed. Found once a result. */
        internal val holds: Boolean by lazy {
            evaluation.problems.isEmpty() && evaluation.outcomes.values.none { it is FeatureOutcome.Failed }
        }

        /** Whether this is the part as opening the document shows it: every step in its order, and no mesh a step of a drag patched. */
        internal val atRest: Boolean get() = !evaluation.provisional && evaluation.inOrder && !meshes.passing

        /**
         * About all its volumes where it is made, null for a part of none: found once a result, on the engine's thread
         * as it places the parts ([placedAhead]), with each mesh's own box, which picking bounds a volume by; the
         * window found them first, framing a large file as it opened (the RC buggy's 642 parts', 2026-11-19).
         */
        internal val bounds: Aabb? by lazy {
            val unbounded = unbounded()
            unbounded.forEach { it.mesh.box }
            (listOfNotNull(lead?.bounds) + unbounded.map { it.body.placedBounds() }).reduceOrNull(Aabb::union)
        }

        /** Its volumes as drawn whose boxes are not found yet: those after what was carried on ([lead]), and those made anew in it. */
        internal fun unbounded(): List<SceneBody> =
            scene.own.let { own -> if (lead == null) own else lead.anew + own.subList(lead.count, own.size) }

        /**
         * What was found of its first [count] volumes, for a result whose evaluation shares them ([carriedOn]): carried on
         * where it was itself carried on so, else found here once. Null where its scene does not draw its volumes in order.
         */
        internal fun leadOf(count: Int): Lead? {
            lead?.takeIf { it.count == count }?.let { return it }
            val own = scene.own
            val volumes = evaluation.bodies.values.take(count)
            val found = volumes.map { it.solid }.associateWith { meshes.byBody[it] }
            if (own.size != evaluation.bodies.size || count > own.size || null in found.values) return null
            val drawn = if (count == own.size) scene.found else SceneBodies(own.subList(0, count).toList())
            val meshes = found.mapValues { checkNotNull(it.value) }
            return Lead(
                count,
                drawn,
                meshes,
                meshes.values.any { it.first.passing },
                meshes.values.flatMap { it.second },
                volumes.map { it.bounds }.reduceOrNull(Aabb::union),
            )
        }

        /** This result with [evaluation] for its own, all else as it is. */
        internal fun withEvaluation(evaluation: Evaluation) =
            PartResult(part, shared, evaluation, scene, colours, meshes, painting, making, reflected, links, lead)

        internal val inPlace = HashMap<ElementId, Scene>()
        internal val inOperation = HashMap<FeatureId, Scene>()
        internal val underOperation = HashMap<FeatureId, Scene>()
        internal val tools = HashMap<FeatureId, SceneBody>()
    }

    /**
     * A part's meshes: [byBody], each body's, with the problems of the faces it could not draw, and [sources], those of
     * the bodies others are moved from.
     */
    internal class Meshes(
        val byBody: Map<Body, Pair<BodyMesh, List<Problem>>>,
        val sources: Map<Body, BodyMesh>,
        /** Whether a step of a drag patched any of them. */
        val passing: Boolean = byBody.values.any { it.first.passing },
    )

    /**
     * What was found of a part's first [count] volumes, carried on to each result whose evaluation shares them
     * ([carriedOn]): their [scene] bodies, their [meshes], whether a step of a drag patched any, the faces they could
     * not draw ([refused]) and the box round them ([bounds]).
     */
    internal class Lead(
        val count: Int,
        val scene: SceneBodies,
        val meshes: Map<Body, Pair<BodyMesh, List<Problem>>>,
        val passing: Boolean,
        val refused: List<Problem>,
        val bounds: Aabb?,
        /** Those of its volumes drawn in place of others' by the edit that made it ([patched]). */
        val anew: List<SceneBody> = emptyList(),
    ) {
        /**
         * This with [drawn] in place of the volumes they stand in for, which were [was], meshed among [found]: all else as
         * found here, never found again but where [drawn] change it, as a box at its edge. Null where [scene] cannot
         * draw them so ([SceneBodies.patched]).
         */
        fun patched(drawn: List<SceneBody>, was: List<Volume>, found: Meshes): Lead? {
            if (drawn.isEmpty()) return this
            val scene = scene.patched(drawn) ?: return null
            val made = drawn.associate { it.body to found.byBody.getValue(it.body) }
            val meshes = PatchedMap.of(meshes, was.map { it.solid }.filter { it !in made }, made)
            val gone = was.mapNotNull { this.meshes[it.solid] }
            val passing = if (gone.any { it.first.passing }) {
                meshes.values.any { it.first.passing }
            } else {
                passing ||
                    made.values.any { it.first.passing }
            }
            val same = gone.all { it.second.isEmpty() } && made.values.all { it.second.isEmpty() }
            val refused = if (same) refused else scene.bodies.flatMap { meshes.getValue(it.body).second }
            val box = bounds
            val bounds = if (box != null && was.all { it.bounds.clearInside(box) }) {
                drawn.fold(box) { all, body -> all.union(body.bounds) }
            } else {
                boundsOf(scene.bodies)
            }
            return Lead(count, scene, meshes, passing, refused, bounds, drawn)
        }
    }

    /** A state undo and redo go to: [document], and what was [hiding] in it. */
    internal class Step(val document: Document, val hiding: Hiding) {
        fun sameAs(other: Step): Boolean = document === other.document && hiding == other.hiding

        // What going from here to the step last asked about did: a history words each of its steps once, however long it
        // grows, and only the newest again as an edit is made.
        private var worded: Pair<Step, String>? = null

        fun changeTo(next: Step): String = worded?.takeIf { it.first.sameAs(next) }?.second
            ?: (if (next.document == document) hidingChange(hiding, next.hiding) else changeBetween(document, next.document))
                .also { worded = next to it }
    }

    /** The steps undo and redo would take from [now]: as they were, the very same lists and document. */
    private class History(val past: List<Step>, val future: List<Step>, val now: Step) {
        fun isFor(past: List<Step>, future: List<Step>, now: Step): Boolean =
            this.past === past && this.future === future && this.now.sameAs(now)
    }

    /** A drawing as made from its part, [drawn], and as it lies on its sheet, [picture]. */
    class MadeDrawing(val drawn: DrawnDrawing, val picture: SheetPicture)

    companion object {
        /** The meshes' chord tolerance in millimetres: how far a drawn surface may stray from the exact one. */
        const val CHORD_TOLERANCE = 0.02

        // Edits kept for undo, and undone ones kept for redo.
        private const val HISTORY = 200

        /** What starts the id of an operation's tool volume in its edit context's scene. */
        const val TOOL = "tool:"

        // How many steps the lists under undo and redo show.
        private const val STEPS_LISTED = 20

        // The first part's colour is the default material's, #7673c6.
        internal val PALETTE = listOf(Rgb(118, 115, 198), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))

        /** The first of "Part 1", "Part 2" and on that no part of [document] is called. */
        fun firstPartName(document: Document): String =
            generateSequence(1) { it + 1 }.map { "$PART_NAME $it" }.first { name -> document.parts.none { it.name == name } }
    }
}

/** What a part is called until the user names it, numbered. */
val PART_NAME: String get() = Language.spoken.part()

/** Code typed over a code volume's [source] and not run: it holds while the volume's code is still that [source]. */
data class CodeDraft(val source: String, val value: TextFieldValue)

/**
 * How far a document's loading has come: [meshed] volumes of [of] found so far, null while none are, and [share], 0 to 1,
 * of all its parts made and meshed, which only grows.
 */
data class Loading(val meshed: Int, val of: Int?, val share: Float = 0f)

/** How the volumes [feature] of the part being edited acts on changed with edits elsewhere; null where they did not. */
internal fun Session.targetChangeOf(feature: FeatureId): TargetChange? = targetsBefore[active]?.changeOf(feature, evaluation)

/**
 * [held], what each part's features acted on before edits elsewhere, after the edit that made [shown] into [next]. A
 * part evaluated as it was holds what it held: each of a large file's parts was looked over again at each step, and
 * each looked up by its id, boxed, in maps of every part (the RC buggy's 642, 2026-11-20).
 */
private fun targetsAfter(held: Map<PartId, TargetsBefore>, shown: Evaluated, next: Evaluated): Map<PartId, TargetsBefore> {
    // Where only some parts were made anew since [shown], those alone are looked at: the others' stand as they were.
    next.partsChangedSince(shown)?.let { changed -> return targetsAfter(held, shown, next, changed) }
    val after = HashMap<PartId, TargetsBefore>()
    for ((id, before) in held) {
        val was = shown.resultOf(id)
        if (was != null && was === next.resultOf(id)) after[id] = before
    }
    for ((id, now) in next.parts) {
        PartsLooked.count++
        val was = shown.resultOf(id)
        if (was == null || was === now) continue
        val moved = (held[id] ?: TargetsBefore()).after(was.part, was.evaluation, now.part, now.evaluation)
        if (!moved.isEmpty()) after[id] = moved
    }
    return after
}

/** [targetsAfter] where only the parts [changed] were made anew since [shown]. */
private fun targetsAfter(
    held: Map<PartId, TargetsBefore>,
    shown: Evaluated,
    next: Evaluated,
    changed: Set<PartId>,
): Map<PartId, TargetsBefore> {
    if (changed.isEmpty()) return held
    val after = HashMap(held)
    for (id in changed) {
        PartsLooked.count++
        val was = shown.resultOf(id)
        val now = next.resultOf(id)
        val moved = when {
            now == null || was == null -> null
            was === now -> continue
            else -> (held[id] ?: TargetsBefore()).after(was.part, was.evaluation, now.part, now.evaluation).takeUnless { it.isEmpty() }
        }
        if (moved == null) after.remove(id) else after[id] = moved
    }
    return after
}

/**
 * Each part of [proposed] that is not the part of [before] it replaces, with that part. Where [proposed] is [before]
 * with one part changed ([Document.updatingPart]), that part alone is looked at; else each is found where it stood
 * first, as an edit keeps the parts' order, and by its id only where it moved. A part new to [proposed] is not among them.
 */
private fun changedParts(before: Document, proposed: Document): List<Pair<Part, Part>> {
    if (proposed.parts === before.parts) return emptyList()
    (proposed.parts as? EditedList<*>)?.changedSince(before.parts)?.let { places ->
        return places.mapNotNull { at -> before.parts[at].takeIf { it !== proposed.parts[at] }?.let { it to proposed.parts[at] } }
    }
    return proposed.parts.indices.mapNotNull { at ->
        val next = proposed.parts[at]
        val was = before.parts.getOrNull(at)?.takeIf { it === next || it.id == next.id } ?: before.partsById[next.id]
        was?.takeIf { it !== next }?.let { it to next }
    }
}

/**
 * Measures, on the engine's thread, the faces of [result]'s parts that stand for those [picked], by body and name: of
 * the parts made again since [before] alone where those are known, the others' faces measured as they were.
 */
private fun measurePicked(result: Evaluated, before: Evaluated, picked: List<FaceKey>) {
    if (picked.isEmpty()) return
    val changed = result.partsChangedSince(before)
    // A part as it was holds the very face picked.
    if (changed != null) picked.forEach { it.face.areaMoments() }
    val parts = changed?.mapNotNull { result.parts[it] } ?: result.parts.values
    for (key in picked) {
        for (part in parts) part.scene.keyNamed(key.body, key.name)?.face?.areaMoments()
    }
}

/** [this] result with each part's sketches as [shown] has them: a solid of an earlier step under the newest sketch. */
private fun Evaluated.sketchedAs(shown: Evaluated): Evaluated =
    withParts(parts.mapValues { (id, result) -> shown.parts[id]?.let { result.withSketchesOf(it) } ?: result })

/** What [read] finds with [result] as the evaluation, in a snapshot of its own: nothing of it is shown. */
private fun <T> Session.withResult(result: Evaluated, read: () -> T): T {
    val trial = Snapshot.takeMutableSnapshot()
    try {
        return trial.enter {
            evaluated = result
            read()
        }
    } finally {
        trial.dispose()
    }
}

/**
 * [body]'s mesh for the view, and why any face of it could not be meshed, said of what made the face: such a face is
 * left out of the view, the rest drawn, and the window goes on, where one face the mesher refuses once stopped it. A mesh that
 * is [passing], a step of a drag's, takes a flat face's from [previous] with the triangles round what changed made again.
 */
internal fun meshOf(body: Body, previous: BodyMesh? = null, passing: Boolean = false): Pair<BodyMesh, List<Problem>> {
    // A mesher of its own: bodies are meshed at once on several threads, and a mesher keeps what it works on.
    val tessellator = Tessellator(Session.CHORD_TOLERANCE, tasks = SideBySide)
    return when (val whole = tessellator.mesh(body, previous, passing)) {
        is Outcome.Done -> whole.value to emptyList()
        is Outcome.Failed -> {
            val faces = body.faces.map { face -> face to tessellator.mesh(Body(listOf(face))) }
            val drawn = faces.mapNotNull { (_, mesh) -> (mesh as? Outcome.Done)?.value }
            val refused = faces.mapNotNull { (face, mesh) ->
                (mesh as? Outcome.Failed)?.failure?.let { failure ->
                    Problem(
                        Message.of("${face.name} cannot be drawn: ") + failure.said,
                        // Whose the face is: what made it, a chamfer's face the chamfer's, never the volume's maker.
                        makerOf(face.name),
                        at = failure.at,
                        faces = listOf(face.name),
                    )
                }
            }
            BodyMesh(drawn.flatMap { it.faces }, drawn.flatMap { it.edges }.distinctBy { it.edge }) to refused
        }
    }
}

/** [this] result with the sketches of [sketched] over its own, standing for the part it was made of. */
internal fun Session.PartResult.withSketchesOf(sketched: Session.PartResult) = withSketchesOf(sketched.evaluation)

internal fun Session.PartResult.withSketchesOf(sketched: Evaluation) = withEvaluation(evaluation.withSketchesOf(sketched))

/**
 * What holds of each part [made], else what held of it before, [held]: [made] itself where every part holds, as it does
 * but beside a failure. A part's result held before holds still, and is not looked over again: each result taken in looked
 * over every part's every outcome (the RC buggy's 642, at each step of a chamfer edited, 2026-11-20).
 */
private fun heldGood(
    made: Map<PartId, Session.PartResult>,
    held: Map<PartId, Session.PartResult>,
    wasMade: Map<PartId, Session.PartResult>?,
): Map<PartId, Session.PartResult> {
    // Each result says once whether it holds: only one that does not is looked up in what held, its id boxed.
    fun holds(id: PartId, now: Session.PartResult) = (now.holds || held[id] === now).also { PartsLooked.count++ }
    // Where [made] is the results [held] was last kept from with some parts' made anew, those alone are looked at: each
    // other part's is as it was kept (every part of the RC buggy's at each step of a chamfer's drag, 2026-11-27).
    val changed = if (wasMade === made) emptySet() else (made as? EditedMap)?.changedSince(wasMade)
    return when {
        wasMade != null && changed != null -> heldGood(made, held, wasMade, changed, ::holds)
        made.all { (id, now) -> holds(id, now) } -> made
        else -> made.mapNotNull { (id, now) -> (if (holds(id, now)) now else held[id])?.let { id to it } }.toMap()
    }
}

/** [heldGood] where only the parts [changed] were made anew since [wasMade], which [held] was kept from. */
private fun heldGood(
    made: Map<PartId, Session.PartResult>,
    held: Map<PartId, Session.PartResult>,
    wasMade: Map<PartId, Session.PartResult>,
    changed: Set<PartId>,
    holds: (PartId, Session.PartResult) -> Boolean,
): Map<PartId, Session.PartResult> = when {
    held === wasMade && changed.all { id -> made[id]?.let { holds(id, it) } != false } -> made
    changed.isEmpty() -> held
    else -> held.edited(changed.associateWith { id -> made[id]?.let { now -> if (holds(id, now)) now else held[id] } })
}

/** How many parts' results were looked at as results came: work, counted and never timed. */
internal object PartsLooked {
    var count = 0L
}

/** [next] with the numbers [result] solved links to written in, of parts and of their places; [next] itself where it solved none. */
private fun solvedIn(next: Document, result: Evaluated): Document = partsSolvedIn(next, result).let {
    result.placing?.placed?.placedIn(it)
        ?: it
}.also {
    // The evaluation is of the document so written: the next edit carries on from it.
    if (result.document === next) result.document = it
}

/**
 * [next] with the numbers [result]'s evaluations solved links to written in, each part as the engine made it: [next]
 * itself where they solved none. A linked instance and a mirror image are made from their source, which holds them.
 */
private fun partsSolvedIn(next: Document, result: Evaluated): Document {
    // Most results solve nothing: they are looked over without a part list made for each, as many parts each edit has.
    result.partsChanged?.let { return partsSolvedIn(next, result, it) }
    if (result.parts.values.all { it.evaluation.links.changedNone }) return next
    val parts = next.parts.map { part ->
        result.parts[part.id]?.evaluation?.takeIf { part.link == null && !next.isMirrorImage(part.id) }?.let(part::solvedAs) ?: part
    }
    return if (parts.indices.all { parts[it] === next.parts[it] }) next else next.copy(parts = parts)
}

/** [partsSolvedIn], where only the parts [changed] were made again: the others' numbers were written as they were made. */
private fun partsSolvedIn(next: Document, result: Evaluated, changed: Set<PartId>): Document = changed.fold(next) { document, id ->
    val part = document.partFound(id)?.takeIf { it.link == null && !document.isMirrorImage(id) }
    val solved = part?.let { result.resultOf(id)?.evaluation?.takeIf { !it.links.changedNone }?.let(part::solvedAs) }
    if (solved == null || solved === part) document else document.updatingPart(id) { solved }
}

/**
 * The name of what is locked that [proposed], changing the parts [changed] of this document, would change: a locked
 * element keeps all it holds and where it stands (regression case 487), a locked volume itself and its sketches, and a
 * locked part all it holds and where it stands; an element whose contents are locked keeps what it holds from every edit made
 * without it, or an element in it, [open] in the [active] part. Null where it changes nothing locked.
 */
private fun Document.lockedBy(changed: List<Pair<Part, Part>>, proposed: Document, active: PartId, open: ElementId?): LockedThing? =
    changed.firstNotNullOfOrNull { (was, next) -> was.lockedChanged(next, open.takeIf { was.id == active }) } ?: lockedPartChanged(proposed)

/** Whether something locked keeps [proposed], changing the parts [changed], from being made, which is offered to unlock then. */
private fun Session.keptByLock(changed: List<Pair<Part, Part>>, proposed: Document): Boolean {
    val open = view.editing
    val locked = document.lockedBy(changed, proposed, active, open) ?: document.lockedLinked(proposed, active, open) ?: return false
    view.unlockOffer = Unlocking.OfThing(locked)
    return true
}

/** The box round [bodies], found side by side without a box made for each: null where there are none. */
private fun boundsOf(bodies: List<SceneBody>): Aabb? {
    if (bodies.isEmpty()) return null
    val low = DoubleArray(3) { Double.POSITIVE_INFINITY }
    val high = DoubleArray(3) { Double.NEGATIVE_INFINITY }
    for (at in bodies.indices) {
        val box = bodies[at].body.bounds
        low[0] = minOf(low[0], box.minX)
        low[1] = minOf(low[1], box.minY)
        low[2] = minOf(low[2], box.minZ)
        high[0] = maxOf(high[0], box.maxX)
        high[1] = maxOf(high[1], box.maxY)
        high[2] = maxOf(high[2], box.maxZ)
    }
    return Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2]))
}

/** Whether this lies inside [box] clear of each of its sides: taken out of what [box] bounds, it leaves [box] as it is. */
private fun Aabb.clearInside(box: Aabb): Boolean =
    listOf(min.x - box.minX, min.y - box.minY, min.z - box.minZ, box.maxX - max.x, box.maxY - max.y, box.maxZ - max.z).all {
        it > 0.0
    }
