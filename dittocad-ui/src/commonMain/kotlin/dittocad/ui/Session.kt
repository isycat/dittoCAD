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
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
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
import dittocad.model.document.importChanged
import dittocad.model.document.keepingImportValues
import dittocad.model.document.lockedChanged
import dittocad.model.document.lockedPartChanged
import dittocad.model.document.parametersAbove
import dittocad.model.document.partFound
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.MIRROR_IMAGE
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetChange
import dittocad.model.evaluation.TargetsBefore
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.leadSharedWith
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.solvedAs
import dittocad.model.evaluation.sourceOf
import dittocad.numbers.Message
import dittocad.numbers.Notation
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.TimeSource

/** Makes [next], a new state of the part being edited, part of the document, as one edit that can be undone. */
fun Session.change(next: Part) = changeDocument(document.updatingPart(active) { next })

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
    private val evaluator = Evaluator(scripts = engineScripts, tasks = SideBySide, traces = featureTraces)

    // The sketch of a drag in an open sketch, solved on the UI thread step by step, apart from the engine's evaluator.
    private val sketching = Evaluator(scripts = engineScripts, tasks = SideBySide)

    // Drawings are made where parts are evaluated, after them, each view projected again only when its part changed.
    private val drawings = DrawingEvaluator()

    /** The drawings open in a tab: each evaluation makes them again from their parts, the others waiting till one opens, which makes it at once. */
    var drawingsShown: Set<DrawingId> = emptySet()
        set(shown) {
            val opening = !field.containsAll(shown)
            field = shown
            if (opening) show(document)
        }

    /** Bodies meshed, and features computed, over the session's life: what an edit, or no edit, costs, counted. */
    internal var bodiesMeshed = 0
        private set

    /** How many times a part was evaluated anew, its result not kept: the work an edit costs, counted (owner, performance). */
    internal var partsEvaluated = 0

    /** How many pairs of parts searches for clashes asked the kernel about, each search's once it ends: work, counted. */
    internal var clashPairsAsked = 0

    /** How many steps of drags in an open sketch were solved on the UI thread, ahead of the engine. */
    internal var sketchSteps = 0
        private set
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
     * every edit made on its source (owner, 2026-11-18).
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
    private val unevaluated by lazy { PartResult(Part(), emptyList(), Evaluator().evaluate(Part()), Scene(emptyList())) }

    // Nothing is known until the first evaluation comes, which, as every other, runs where [evaluations] runs it: a large
    // file opens in a tab at once, its model coming when it is meshed, the window never waiting for it.
    // Taken by the window only: in from the engine, or placed anew for where the view is to stand ([placeAside]).
    internal var evaluated: Evaluated by mutableStateOf(Evaluated(emptyMap(), Duration.ZERO))

    // Each part's last result in which nothing failed, kept with the result each evaluation brings.
    private var lastGood: Map<PartId, PartResult> by mutableStateOf(emptyMap())

    /**
     * The bodies of [part] as they stood when nothing in it last failed, while something in it fails now; null while
     * nothing does, or nothing has held yet.
     */
    internal val lastGoodScene: Scene? get() = lastGood[active]?.takeIf { it !== resultOf(active) }?.scene

    internal val placingsAside = PlacingsAside()

    /** Where the parts clash, as last found beside the engine; null before it is, or with one part. */
    internal var clashing: Clashing? by mutableStateOf(null)

    /** The search for clashes under way or left for [searchClashes], if any: a later one stands for it. */
    internal var clashSearch: Clashing.Search? = null

    /** What evaluating [part] found. */
    val evaluation: Evaluation get() = resultOf(active).evaluation

    /** The bodies of [part], as the viewport draws them. */
    val scene: Scene get() = resultOf(active).scene

    /** How long evaluating the parts the last edit changed and meshing their bodies took. */
    val evaluationTime: Duration get() = evaluated.time

    /** Whether the document's latest edit is still being evaluated; [evaluation] is the one before it until then. */
    var evaluating: Boolean by mutableStateOf(false)
        private set

    // The number of the latest edit: a result for an earlier one is never shown.
    private var revision = 0

    // The document as it was when a drag began: everything the drag changes is one edit, undone at once. What holds
    // its answer while a drag is under way, as the action bar does, asks again when it begins and when it ends.
    private var gestureStart: Document? by mutableStateOf(null)

    /** Whether a sketch's regions apart from each other, swept together, go on as a derived volume each. */
    var splitsRegions: Boolean by mutableStateOf(false)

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

    inner class ToolEdit {
        /** Opens a tool: from here on, what changes the document is the tool's. */
        fun open() {
            check(toolStart == null) { "a tool is open already" }
            gestureStart = document
            toolStart = document
        }

        /** Makes all the open tool changed one edit that can be undone. */
        fun apply() {
            if (toolStart == null) return
            toolStart = null
            dragInTool = null
            endGesture()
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
            typed.forget()
            if (start != document) show(start) else settle()
        }
    }

    // Whether the drag under way was taken back by undo or redo: what it would still change, until it is let go, is not
    // made (report 576: a drag going on after Ctrl+Z wrote the undone pull back as a step of its own).
    private var dragDropped = false

    /** Starts a drag that changes the document as it goes; [endGesture] makes all it changed one edit. */
    fun beginGesture() {
        dragDropped = false
        if (toolStart != null) dragInTool = document else gestureStart = document
    }

    /** Takes back the drag under way, where one is, as if it had never begun; whether one was. */
    private fun dropDrag(): Boolean {
        val start = gestureStart ?: return false
        gestureStart = null
        dragDropped = true
        view.dragging = null
        if (start != document) show(start)
        return true
    }

    /** The document as the drag under way began, or as it is where none is. */
    val gestureFrom: Document get() = (if (toolStart != null) dragInTool else gestureStart) ?: document

    /** Puts the document back as it was when the drag began, the drag still under way: it has come back where it started. */
    fun backToGestureStart() {
        (if (toolStart != null) dragInTool else gestureStart)?.takeIf { it != document }?.let(::show)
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
            return result
        }
    }

    /** Ends the drag [beginGesture] started: what it changed becomes one edit that can be undone, or part of the open tool. */
    fun endGesture() {
        dragDropped = false
        if (toolStart != null) {
            dragInTool = null
            return
        }
        val start = gestureStart ?: return
        gestureStart = null
        if (document != start) {
            past = (past + Step(start, view.hiding)).takeLast(HISTORY)
            future = emptyList()
        }
        settle()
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
            if (kept) return
            future = redo
            if (start != document) show(start)
        }
    }

    // Whether the document as it is was last evaluated as a step of a drag: cuts may be out of their order, clashes as before it.
    private var passing = false

    /** Evaluates the document again where a step of a drag evaluated it last: every cut in its place, the clashes found. */
    private fun settle() {
        if (passing) show(document)
    }

    val view = PartView(this).also { it.groups.load(document.groups) }

    // Read by a value typed live, which Escape takes back out of the history (ValueEdit.kt).
    internal var past: List<Step> by mutableStateOf(emptyList())
        private set
    private var future: List<Step> by mutableStateOf(emptyList())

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
        private set

    /** What waits for the document opened to be taken in, as a file's fillets found: never ahead of the opening. */
    internal val whenOpened = AfterOpening()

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
        val shown = Units.shown
        val seen = seenNow()
        ownRuns.run({ evaluate(opened, previous = null, emptySet(), shown, dragging = false).placedFrom(seen) }) { ended ->
            ended.fold({ placedForNow(it) { placed -> openedCame(asked, placed, opening) } }) { if (asked == revision) stopped(it) }
        }
    }

    /**
     * The evaluation of the document opened, asked for as edit [asked] as [opening] began, come: taken in, unless a later
     * one stands for it.
     */
    private fun openedCame(asked: Int, result: Evaluated, opening: OpenStart?) {
        if (asked != revision) return
        opening?.let { open ->
            val volumes = result.parts.values.distinct().sumOf { it.meshes.byBody.size }
            open.done(OpenTime(open.name, open.read, result.making, result.time - result.making, volumes, open.asked.elapsedNow()))
        }
        evaluated = result
        lastGood = heldGood(result.parts, lastGood)
        // What fails as the document opens is where edits are measured from: none of it is new.
        newFailures.seen(opened, failedOf(result))
        findClashes(opened)
        evaluating = false
        loading = null
        // An assembly, parts held by joints, opens looked at whole, every part's faces to pick, as other systems open one.
        val held = opened.joints.isNotEmpty() || opened.assemblies.isNotEmpty() || opened.places.isNotEmpty()
        if (opened.parts.size > 1 && held) view.enterPart(null)
        view.findGroups()
        view.framedOnce()
        // A file from an older version is made as it was, as part of opening it: nothing to undo, nothing to save.
        upgradeOnOpen { opening?.told?.invoke(this, it) }
        whenOpened.opened()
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

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /**
     * What undoing would undo, the next first, each in a few words; as many as a list of them shows. Worked out once for
     * each history, however often the window draws them.
     */
    val undoSteps: List<String>
        get() = worded().first

    /** What redoing would redo, the next first, each in a few words; as many as a list of them shows. */
    val redoSteps: List<String>
        get() = worded().second

    // The words worked out last, with the history they were worked out for.
    private var wordedFor: History? = null
    private var words: Pair<List<String>, List<String>> = emptyList<String>() to emptyList()

    private fun worded(): Pair<List<String>, List<String>> {
        // A drag under way is no edit yet: the history is worded as it stood when the drag began, so that each step of
        // the drag words nothing anew.
        val (before, after, now) = Triple(past, future, gestureStart?.let { Step(it, view.hiding) } ?: here)
        if (wordedFor?.isFor(before, after, now) == true) return words
        words = before.indices.reversed().take(STEPS_LISTED).map { at -> before[at].changeTo(before.getOrNull(at + 1) ?: now) } to
            after.indices.reversed().take(STEPS_LISTED).map { at -> (after.getOrNull(at + 1) ?: now).changeTo(after[at]) }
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
        future = (future + here + back.drop(1).reversed()).takeLast(HISTORY)
        past = past.dropLast(count)
        if (forget) future = future.dropLast(count)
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

    // What was hidden first, so the evaluation of the document lets go of what it no longer has. A handle waiting for a
    // click, and the size it opened, were the document's as it was: they go with it (report 576).
    private fun go(step: Step) {
        view.reaching = null
        view.editingSize = null
        view.hiding = step.hiding
        if (step.document != document) show(step.document)
    }

    /** What the view hides: each change a step undo takes back, as an edit of the document is. */
    internal var hiding: Hiding
        get() = view.hiding
        set(next) {
            if (next == view.hiding) return
            made = null
            making = null
            past = (past + here).takeLast(HISTORY)
            future = emptyList()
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
     * operation changed as it left it; with [tool], that operation's tool volume too.
     */
    fun sceneFor(element: ElementId?, operation: FeatureId? = null, tool: FeatureId? = null, under: Boolean = false): Scene {
        val scene = when {
            operation != null && under -> resultOf(active).underOperation.getOrPut(operation) { underOperation(operation, ::sceneBody) }
            operation != null -> resultOf(active).inOperation.getOrPut(operation) { inOperation(operation) }
            element != null -> resultOf(active).inPlace.getOrPut(element) { inPlace(element) }
            else -> scene
        }
        return tool?.let(::toolOf)?.let { Scene(scene.bodies + it) } ?: scene
    }

    /**
     * What [feature], an operation, looks like in its edit context: the bodies it made or changed as it left them, and
     * every other body as the part has it.
     */
    private fun inOperation(feature: FeatureId): Scene {
        val own = evaluation.featureBodies[feature].orEmpty()
        val drawn = own.map { (id, body) ->
            scene.body(id.value)?.takeIf { it.body === body }
                ?: sceneBody(id, body)
        }
        val around = scene.bodies.filter { BodyId(it.id) !in own }
        return Scene(drawn + around)
    }

    /**
     * The tool volume of [feature], an operation of the part being edited, as the viewport draws it, under an id of its
     * own ([TOOL]), as [toolBody] draws it; null where it has none.
     */
    private fun toolOf(feature: FeatureId): SceneBody? {
        val tools = resultOf(active).tools
        tools[feature]?.let { return it }
        val body = evaluation.tools[feature] ?: return null
        return toolBody(feature, body, meshOf(body).first).also { tools[feature] = it }
    }

    private fun inPlace(element: ElementId): Scene {
        val inside = part.within(element)
        val own = evaluation.elementBodies[element].orEmpty()
        val around = scene.bodies.filter {
            part.elementMaking(BodyId(it.id)) !in inside
        }
        val drawn = own.map { (id, body) ->
            scene.body(id.value)?.takeIf { it.body === body }
                ?: sceneBody(id, body)
        }
        return Scene(drawn + around)
    }

    /** [body], made with [id], as the view draws it in the part being edited: see [Painting]. */
    private fun sceneBody(id: BodyId, body: Body) = painting.sceneBody(id, body, meshOf(body).first)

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
        past = past.dropLast(1)
        view.select(just.from)
        show(before.document)
        if (!just.otherwise(problem)) view.refused = problem
        return true
    }

    /** The document as it opened, set as part of opening it, as a file of an older version is made: nothing to undo or save. */
    internal var asOpened: Document
        get() = saved
        set(value) = show(value.also { saved = it })

    /** Marks the document as it is now as saved, in the file [title] at [place]. */
    fun markSaved(title: String, place: String?) {
        saved = document
        view.groups.changed = false
        this.title = title
        this.place = place
    }

    private fun edit(proposed: Document, refreshing: Boolean = false) {
        // What changes nothing is no edit, and nothing to undo; nor is what a drag taken back would still change.
        if (proposed == document || dragDropped) return
        // Each part changed, with what it was: a part the edit leaves as it was is asked nothing, and each found by its
        // id at once, not by going through every part for each (a chamfer's size changed in one of the RC buggy's 642
        // parts went through them all three times a step, 2026-11-19).
        val changed = changedParts(document, proposed)
        // A locked element keeps all it holds and where it stands until it is unlocked (owner report 487).
        // Refused, it is offered to unlock at the heads-up place, as a locked parameter is: one question for every lock.
        document.lockedBy(changed, proposed)?.let { locked ->
            view.unlockOffer = Unlocking.OfThing(locked)
            return
        }
        // A part imported from another document is that document's to change, but for its parameters' values (report 516).
        if (!refreshing) {
            changed.firstNotNullOfOrNull { (was, next) -> was.importChanged(next) }?.let { why -> return refuse(Problem(why)) }
        }
        // Each part changed as it keeps its imports' values, found by the part it replaces, never by a map of every part.
        val keptValues = changed.map { (was, next) -> next to was.keepingImportValues(next) }
        val kept = if (refreshing || keptValues.all { (next, part) -> part === next }) {
            proposed
        } else {
            proposed.copy(parts = proposed.parts.map { next -> keptValues.firstOrNull { it.first === next }?.second ?: next })
        }
        // Every linked assembly holds what its source holds, so an edit of the source shows in each instance.
        val next = instancesFollowing(kept)
        linkOffer = null
        // The value typed into what was just made, before anything else changed, is part of making it.
        val valuing = made === document && view.opening?.let { valuesOnly(it.feature, next) } == true
        made = null
        making = null
        if (gestureStart == null && !valuing) {
            past = (past + here).takeLast(HISTORY)
            future = emptyList()
        }
        show(next)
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
    private fun show(next: Document, links: Boolean = false) {
        document = next
        // While what links hold is evaluated, a drag's step waits for it: the part never shows a step the links lag.
        if (following && !links && gestureStart != null) {
            held = true
            return
        }
        if (next.parts.none { it.id == active }) active = next.parts.first().id
        // An instance opened that is no longer one, as unlinked, is edited as itself.
        if (next.parts.none { it.id == seenAs }) seenAs = active else editedPart = next.sourceOf(seenAs)
        val asked = ++revision
        val before = evaluated
        val dragging = gestureStart != null
        passing = dragging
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
        val picked = view.selection.picks.faces.map { it.body to it.face.name }
        // A drag in an open sketch solves the sketch here, at once, each step; what the sketch sweeps follows off this
        // thread, the newest step each time the engine is free, never holding a frame.
        val sketched = view.sketch.feature.takeIf { dragging }?.let { sketchedStep(next, before, it) }
        if (sketched != null) evaluated = sketched
        val made = next.apartIn(editedPart, shownApart)
        // The other parts placed with it as the window will draw them, from where the view stands ([placedAhead]).
        val seen = seenNow()
        val evaluating = { evaluate(made, before, drawn, shown, dragging).placedFrom(seen, before) }
        running({ evaluating().also { measurePicked(it.parts.values, picked) } }) { ended ->
            ended.fold({ placedForNow(it) { placed -> evaluated(next, asked, Result.success(placed), dragging, sketched != null) } }) {
                evaluated(next, asked, ended, dragging, sketchDrag = sketched != null)
            }
        }
    }

    /**
     * The engine's evaluation of [next], asked for as edit [asked] while [dragging] or not, come: shown, unless a later
     * one stands for it; a step of a drag in an open sketch, [sketchDrag], is shown under the newest step's sketch.
     */
    private fun evaluated(next: Document, asked: Int, ended: Result<Evaluated>, dragging: Boolean, sketchDrag: Boolean) {
        // A later step's solid is shown already, or, a sketch drag aside, a later step asks for its own.
        if (asked <= solidShown || (asked != revision && !sketchDrag)) return
        val result = ended.getOrElse {
            if (asked == revision) stopped(it)
            release()
            return
        }
        if (asked != revision) return shown(next, asked, result, dragging)
        // The numbers the engine solved links to are written as part of the edit shown: what they hold is where it shows.
        val solved = solvedIn(next, result).also {
            if (document === next) document = it
            // The evaluation is of the document so written: the next edit carries on from it.
            if (result.document === next) result.document = it
        }
        if (!followsLinks(result)) shown(solved, asked, result, dragging)
    }

    /** Shows [result], the engine's evaluation of [next] asked for as edit [asked] while [dragging] or not. */
    private fun shown(next: Document, asked: Int, result: Evaluated, dragging: Boolean) {
        follows = 0
        solidShown = asked
        targetsBefore = targetsAfter(targetsBefore, evaluated, result)
        // A solid of an earlier step of a sketch drag shows with the sketch as the newest step left it.
        evaluated = if (asked == revision) result else result.sketchedAs(evaluated)
        lastGood = heldGood(result.parts, lastGood)
        if (asked != revision) return
        newFailures.seen(next, failedOf(result))
        // A drag's steps keep the clashes found before it; its end is evaluated again, and found then.
        if (!dragging) findClashes(next)
        evaluating = false
        stopping = null
        if (refusedMaking()) return
        view.follow()
        release()
    }

    /**
     * Whether links made by snapping move what they hold in [result], which is then not shown: what they hold moves
     * first, and the part shows when it is evaluated as one (owner, 2026-11-18: a cut linked to a plate's top took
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
     * Each part of [next] as a step of a drag in its open sketch [sketch] shows it at once: the sketch solved anew, on
     * this thread, and its volumes as [before] showed them, until the engine's evaluation of the step comes.
     */
    private fun sketchedStep(next: Document, before: Evaluated, sketch: FeatureId): Evaluated? {
        val parts = before.parts.mapValues { (id, shown) ->
            next.parts.firstOrNull { it.id == id }?.let { part -> sketchedAlone(next, part, sketch, shown) } ?: shown
        }
        return before.withParts(parts).takeIf { parts != before.parts }
    }

    private fun stopped(fault: Throwable) {
        evaluating = false
        loading = null
        val problem = Problem("it could not be evaluated: ${fault.message ?: fault::class.simpleName}")
        if (!refusedMaking(problem)) stopping = problem
    }

    /**
     * Makes [next] the document as part of the last edit, undone with it: what a link made by snapping moves, and the
     * link itself.
     */
    internal var amended: Document
        get() = document
        set(next) {
            if (next != document) show(next)
        }

    /** The orders a dragged row is weighed by, those that repeat from one place to the next kept. */
    internal val placings = Placings()

    /** What evaluating part [part] found, and its bodies as the viewport draws them. */
    fun resultOf(part: PartId): PartResult = evaluated.resultOf(part) ?: unevaluated

    /** The parts as the last evaluation placed them, so their joints hold; null before the first. */
    internal val placing: JointPlacing? get() = evaluated.placing

    /**
     * Finds where [made]'s parts clash, as the last evaluation made them, behind the engine ([Evaluations.runBehind]),
     * one pair of parts at a time ([Clashing.Search]): never on the interface thread, never holding up an evaluation,
     * an opening, a pick or what the window asks aside, however long the kernel's intersections take. It runs once for
     * each change of the model and then stops: a pair of two parts unchanged, standing where they stood, keeps the
     * answer it had, so an edit asks only the pairs of what it changed, and turning the view, hovering and picking ask
     * none. A later search drops this one, the pair it is in the middle of included. Where nothing runs beside the
     * engine ([Evaluations.hasBesides]), the search waits for [searchClashes]: an opening never waits for it.
     */
    private fun findClashes(made: Document) {
        val placing = evaluated.placing.takeIf { made.parts.size > 1 }
        if (placing == null) {
            dropClashSearch(null)
            if (made.parts.size < 2) clashing = null
            return
        }
        val parts = evaluated.parts
        // The meshes the view draws: a pair whose meshes only touch is never intersected exactly (report 572).
        val meshOf = { id: PartId, body: Body -> parts[id]?.meshes?.byBody?.get(body)?.first }
        // From the search under way, if any, which it is dropped for; else the clashes last found.
        val evaluationOf = { id: PartId -> parts[id]?.evaluation ?: unevaluated.evaluation }
        val search = Clashing.Search(
            made, evaluationOf, placing, clashing.takeIf { clashSearch == null }, meshOf = meshOf, meshTolerance = CHORD_TOLERANCE,
            width = evaluations.behindWidth, onOwnThreads = true, madeFrom = parts, previous = clashSearch,
        )
        dropClashSearch(search)
        clashSearch = search
        // Where nothing runs beside the engine, the pairs are found here, and asked once something asks for them.
        if (!evaluations.hasBesides && search.done) {
            clashSearch = null
            clashing = search.found()
        }
        if (!evaluations.hasBesides) return
        val unmeshed = made.parts.sumOf { part -> parts[part.id]?.evaluation?.bodies?.values?.count { meshOf(part.id, it) == null } ?: 0 }
        val told = ClashSearchTold(made.parts.size, unmeshed)

        // One pair behind after another while it is the search wanted, each clash shown as soon as it is found.
        fun searchOn(asked: Clashing.Search) {
            if (clashSearch !== asked) return
            asked.toShow(clashing)?.let { clashing = it }
            told.after(asked, clashing?.clashes?.size ?: 0)
            if (asked.done) {
                clashSearch = null
                clashPairsAsked += asked.asked
            } else {
                evaluations.runBehind(asked::step, ::searchOn)
            }
        }
        // Its pairs found and the first asked behind the engine, never on the window's thread.
        evaluations.runBehind(search::step, ::searchOn)
    }

    /**
     * Evaluates every part of [next], taking from [previous] the result of each part neither it nor the document's
     * parameters changed. A step of a drag, [dragging], evaluates a part in passing ([Evaluator.evaluate]); what that
     * left out of its order is evaluated again once the drag is over.
     */
    private fun evaluate(next: Document, previous: Evaluated?, drawn: Set<DrawingId>, shown: Notation, dragging: Boolean): Evaluated {
        val start = TimeSource.Monotonic.markNow()
        // Every part's files at once, on every processor, before the parts are evaluated one by one: part of making them.
        val reading = TimeSource.Monotonic.markNow()
        evaluator.readAhead(next)
        val read = reading.elapsedNow()
        val carried = previous?.let { before ->
            next.evaluationCarriedOn(before, dragging, unevaluated.evaluation, shown) { indexed, across, was, reflected ->
                if (reflected) {
                    mirrorImage(next, indexed, was, dragging, shown)
                } else {
                    was?.keptFor(next, indexed, dragging, across)
                        ?: evaluatePart(next, indexed.value, indexed.index, dragging, shown, was, across = across).also { partsEvaluated++ }
                }
            }
        }
        val mirrored = carried?.mirrored ?: mirrorImages(next, previous, dragging, shown)
        val (made, parts, placing) = carried?.let { Triple(it.made, it.parts, it.placing) }
            ?: next.madeAndPlaced(mirrored, unevaluated.evaluation, previous?.placing, shown) { placed, first ->
                madeAsFeaturesMake(next, previous, dragging, shown, placed, first)
            }
        val drawingsMade = next.drawings.filter { it.id in drawn }.associate { drawing ->
            val drawn = drawings.evaluate(drawing, parts[drawing.part]?.evaluation, Units.onModelOf(shown))
            val partName = next.parts.firstOrNull { it.id == drawing.part }?.name ?: drawing.part.value
            drawing.id to MadeDrawing(drawn, SheetLayout.picture(drawn, partName))
        }
        val making = made.values.fold(read) { sum, part -> sum + part.making }
        return Evaluated(
            parts,
            start.elapsedNow(),
            drawingsMade,
            making,
            placing,
            document = next,
            made = made,
            mirrored = mirrored,
            atRest = !dragging,
            previous = previous,
        )
    }

    /** The other parts' volumes the last evaluation placed as the window draws them ([placedAhead]). */
    internal val placedAhead: Map<PartId, PlacedAhead> get() = evaluated.placedAhead

    /**
     * Each part not a linked instance as its features make it: a linked instance is its source's result, made and meshed
     * once however many instances stand for it; a part made reflected is made as its features make it only where a part
     * shows it so.
     */
    private fun madeAsFeaturesMake(
        next: Document,
        previous: Evaluated?,
        dragging: Boolean,
        writes: Notation,
        placed: ((PartId) -> Transform)? = null,
        first: Map<PartId, PartResult> = emptyMap(),
    ): Map<PartId, PartResult> {
        val shownAsMade = next.parts.filterNot { next.isMirrorImage(it.id) }.mapTo(HashSet()) { next.sourceOf(it.id) }
        return next.madeInLinkOrder(next.parts.withIndex().filter { it.value.link == null && it.value.id in shownAsMade }, placed) {
                indexed,
                across,
                made,
            ->
            // Looked up by the id's text: each of a large file's parts was boxed to look up at each step of a drag.
            val (index, part) = indexed
            val before = made[part.id] ?: first[part.id] ?: previous?.resultOf(part.id)
            before?.keptFor(next, indexed, dragging, across)
                ?: evaluatePart(next, part, index, dragging, writes, before, across = across).also { partsEvaluated++ }
        }
    }

    /**
     * Each mirror image's result: its source's evaluation reflected, and meshed as that, made again only as the source
     * changes.
     */
    private fun mirrorImages(next: Document, previous: Evaluated?, dragging: Boolean, writes: Notation): Map<PartId, PartResult> =
        next.parts.withIndex().filter { next.isMirrorImage(it.value.id) }.associate { image ->
            image.value.id to mirrorImage(next, image, previous?.parts?.get(image.value.id), dragging, writes)
        }

    /** Mirror image [image] of [next], by its place among the parts: its source's evaluation reflected, as [before] where that stands for it. */
    private fun mirrorImage(next: Document, image: IndexedValue<Part>, before: PartResult?, dragging: Boolean, writes: Notation) =
        next.part(next.sourceOf(image.value.id)).let { source ->
            before?.imageKeptFor(next, source, image.index, dragging)
                ?: evaluatePart(next, source, image.index, dragging, writes, before, reflected = true).also { partsEvaluated++ }
        }

    /**
     * Evaluates [part] of [document], its bodies coloured from [colours] along the palette; a body the evaluator hands
     * back as it was in [previous], unchanged by the edit, keeps the mesh it had there and the faces it could not draw,
     * so an edit meshes only what it changed. A step of a drag, [dragging], is evaluated in passing.
     */
    private fun evaluatePart(
        document: Document,
        part: Part,
        colours: Int,
        dragging: Boolean,
        writes: Notation,
        previous: PartResult? = null,
        reflected: Boolean = false,
        across: Map<SnapLink, SnapLink> = emptyMap(),
    ): PartResult {
        val making = TimeSource.Monotonic.markNow()
        val evaluated = checkNotNull(evaluator.evaluateAsMade(document, part.id, dragging, writes = writes, across = across))
            .reflectedWhere(reflected)
        val made = making.elapsedNow()
        // Each part's colours start further along the palette, so parts side by side tell apart.
        val painting = Painting(part, evaluated, colours, PALETTE)
        val taken = takenIn(evaluated, painting, carriedOn(evaluated, colours, dragging, previous, reflected), previous, dragging)
        val lead = taken.lead
        val meshes = taken.meshes
        // A face that cannot be drawn is named as the user calls it, in the user's words, as every problem is.
        val refused = taken.refused.map { Names.inProblem(part, it) }
        return PartResult(
            // The part as made: with the numbers the links it holds were solved to, which the window writes into it.
            part.solvedAs(evaluated),
            document.parametersAbove(part.id),
            evaluated.withProblems(refused),
            Scene(lead?.scene?.then(taken.drawn) ?: SceneBodies(taken.drawn), SceneBodies.NONE),
            colours,
            meshes,
            painting,
            made,
            reflected,
            document.linksReadBy(part.id, across),
            lead,
        )
    }

    /**
     * What the window makes of [evaluated]'s volumes, painted by [painting]: where [found] carries on what [previous]
     * found of its first volumes, those made anew in their places drawn in them and those after them alone meshed and
     * drawn; else all of them, those [found] made meshed once. A step of a drag, [dragging], is meshed in passing.
     */
    private fun takenIn(
        evaluated: Evaluation,
        painting: Painting,
        found: VolumesCarried?,
        previous: PartResult?,
        dragging: Boolean,
    ): TakenIn {
        // Made for each result: the first evaluation runs as the session is made, before what is declared after it.
        val carried = found?.let { Meshing().of(it.bodies, previous, dragging, it.sources) }
        val drawn = carried?.let { meshed ->
            painting.sceneOf(checkNotNull(found).bodies) { meshed.byBody.getValue(it).first }.keepingBodiesOf(previous?.scene)
        }
        // The volumes an edit made anew in their places drawn in them, where they draw as many faces as those they stand in for.
        val lead = found?.let { it.lead.patched(checkNotNull(drawn).subList(0, it.replaced.size), it.was, checkNotNull(carried)) }
        if (found != null && lead != null) {
            val meshed = checkNotNull(carried)
            val meshes = Meshes(JoinedMap(lead.meshes, meshed.byBody), meshed.sources, lead.passing || meshed.passing)
            val refused = lead.refused + found.after.values.flatMap { meshed.byBody.getValue(it).second }
            return TakenIn(lead, checkNotNull(drawn).let { it.subList(found.replaced.size, it.size) }, meshes, refused)
        }
        val meshed = Meshing().of(evaluated.bodies, previous, dragging, null, carried)
        val all = painting.sceneOf(evaluated.bodies) { meshed.byBody.getValue(it).first }.keepingBodiesOf(previous?.scene)
        return TakenIn(null, all, meshed, meshed.byBody.values.flatMap { it.second })
    }

    /** What [takenIn] made: what was carried on, [lead], the volumes [drawn] after it, all their [meshes], and the faces [refused]. */
    private class TakenIn(val lead: Lead?, val drawn: List<SceneBody>, val meshes: Meshes, val refused: List<Problem>)

    /** Meshes the bodies of each part's result, keeping what the result before it meshed. */
    private inner class Meshing {
        /** [body]'s mesh moved from its source's, among [found] or [kept], else meshed itself. */
        private fun movedOrMeshed(body: Body, kept: (Body) -> BodyMesh?, found: HashMap<Body, BodyMesh>): Pair<BodyMesh, List<Problem>> =
            movedMeshOf(body, kept, found)?.let { it to emptyList() } ?: meshOf(body).also { bodiesMeshed++ }

        /**
         * [bodies]' meshes: those [previous] has, kept, and the rest meshed, each body moved from another as that other, once,
         * and each other body itself; all of it at once, on as many processors as the platform has, each body on its own.
         * [sources] holds the meshes others are moved from, as found so far, and [also] those made for this result already.
         */
        fun of(
            bodies: Map<BodyId, Body>,
            previous: PartResult?,
            dragging: Boolean,
            sources: HashMap<Body, BodyMesh>?,
            also: Meshes? = null,
        ): Meshes {
            val meshed = previous?.meshes?.byBody.orEmpty()
            val made = also?.byBody.orEmpty()
            // A mesh a step of a drag patched is shown for no volume once the drag is over; one just made, [also], is kept.
            val before = { body: Body -> made[body] ?: meshed[body]?.takeIf { dragging || !it.first.passing } }
            // A source's mesh is kept as it was: one meshed as a source, or as a body shown where it stood, as each volume of a
            // group is until the group first moves (report 551: the first move of a group meshed all it holds again).
            val keptSources = previous?.meshes?.sources.orEmpty()
            val kept = { body: Body -> before(body)?.first ?: keptSources[body] }
            val anew = bodies.entries.filter { (_, body) -> before(body) == null }
            val sourcesWanted = anew.mapNotNull { it.value.motion?.source }.distinct().filter { kept(it) == null }
            val plain = anew.filter { it.value.motion == null }
            val count = sourcesWanted.size + plain.size
            val done = AtomicInt(0)
            // While the document opens, each volume meshed is counted where the user sees it.
            val counted = { if (loading != null) loading = Loading(done.addAndFetch(1), count) }
            if (loading != null && count > 0) loading = Loading(0, count)
            val meshedSources = inParallel(sourcesWanted) { source ->
                (source to Tessellator(CHORD_TOLERANCE, tasks = SideBySide).mesh(source)).also { counted() }
            }
            // A body an edit made anew keeps the meshes of the faces the edit left as they were.
            val was = previous?.evaluation?.bodies.orEmpty()
            val meshedPlain = inParallel(plain) { (id, body) ->
                (body to meshOf(body, was[id]?.let(meshed::get)?.first, dragging)).also { counted() }
            }.toMap()
            bodiesMeshed += sourcesWanted.size + plain.size
            val found = sources ?: HashMap()
            meshedSources.forEach { (source, mesh) -> (mesh as? Outcome.Done)?.let { found[source] = it.value } }
            val meshes = bodies.values.associateWith { body ->
                before(body) ?: meshedPlain[body] ?: movedOrMeshed(body, kept, found)
            }
            keepSources(bodies.values, kept, found)
            return Meshes(meshes, found, meshes.values.any { it.first.passing })
        }
    }

    /**
     * [part] as a step of a drag in its open sketch [sketch] shows it at once: the sketch, and the steps before the first
     * that reads it, evaluated by [sketching] on this thread, over the volumes [previous] shows. It stands for the part
     * [previous] was made of, so the engine still evaluates [part]; and it is not at rest. Null where [sketch] is not
     * [part]'s, or nothing reads it.
     */
    private fun sketchedAlone(document: Document, part: Part, sketch: FeatureId, previous: PartResult): PartResult? {
        if (part.featureOrNull(sketch) == null) return null
        val order = previous.evaluation.order
        // From the first step that sweeps or reads the sketch on, all is left to the engine: none of it moves the sketch.
        // A sketch nothing reads is solved here all the same, after the last step it is drawn on, never left to the
        // engine alone: what reads it at once, as each step of Fully define, finds it as it is now.
        val reads = order.indexOfFirst { part.featureOrNull(it)?.definition?.sketchesRead?.contains(sketch) == true }
        val first = reads.takeIf { it >= 0 } ?: (part.feature(sketch).buildsOn().maxOfOrNull(order::indexOf)?.plus(1) ?: 0)
        val held = order.drop(first).toSet()
        val drawn = part.copy(features = part.features.filter { it.id !in held })
        val sketched = sketching.evaluate(document.copy(parts = document.parts.map { if (it.id == part.id) drawn else it }), part.id, true)
        sketchSteps++
        return previous.withSketchesOf(sketched)
    }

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
        /** Whether all of it holds: no problem, and no feature failed. Found once a result. */
        internal val holds: Boolean by lazy {
            evaluation.problems.isEmpty() && evaluation.outcomes.values.none { it is FeatureOutcome.Failed }
        }

        /** Whether this is the part as opening the document shows it: every step in its order, and no mesh a step of a drag patched. */
        internal val atRest: Boolean get() = evaluation.inOrder && !meshes.passing

        /**
         * About all its volumes where it is made, null for a part of none: found once a result, on the engine's thread
         * as it places the parts ([placedAhead]), with each mesh's own box, which picking bounds a volume by; the
         * window found them first, framing a large file as it opened (the RC buggy's 642 parts', 2026-11-19).
         */
        internal val bounds: Aabb? by lazy {
            val unbounded = unbounded()
            unbounded.forEach { it.mesh.box }
            (listOfNotNull(lead?.bounds) + unbounded.map { it.body.bounds }).reduceOrNull(Aabb::union)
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
            val bodies = evaluation.bodies.values.take(count)
            val found = bodies.associateWith { meshes.byBody[it] }
            if (own.size != evaluation.bodies.size || count > own.size || null in found.values) return null
            val drawn = if (count == own.size) scene.found else SceneBodies(own.subList(0, count).toList())
            val meshes = found.mapValues { checkNotNull(it.value) }
            return Lead(
                count,
                drawn,
                meshes,
                meshes.values.any { it.first.passing },
                meshes.values.flatMap { it.second },
                bodies.map { it.bounds }.reduceOrNull(Aabb::union),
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
        fun patched(drawn: List<SceneBody>, was: List<Body>, found: Meshes): Lead? {
            if (drawn.isEmpty()) return this
            val scene = scene.patched(drawn) ?: return null
            val made = drawn.associate { it.body to found.byBody.getValue(it.body) }
            val meshes = PatchedMap.of(meshes, was.filter { it !in made }, made)
            val gone = was.mapNotNull { this.meshes[it] }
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
                drawn.fold(box) { all, body -> all.union(body.body.bounds) }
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

        // The first part's colour is the default material's, #7673c6 (owner, 2026-11-19).
        internal val PALETTE = listOf(Rgb(118, 115, 198), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))

        /** The first of "Part 1", "Part 2" and on that no part of [document] is called. */
        fun firstPartName(document: Document): String =
            generateSequence(1) { it + 1 }.map { "$PART_NAME $it" }.first { name -> document.parts.none { it.name == name } }
    }
}

/** What a part is called until the user names it, numbered. */
const val PART_NAME = "Part"

/** Code typed over a code volume's [source] and not run: it holds while the volume's code is still that [source]. */
data class CodeDraft(val source: String, val value: TextFieldValue)

/** How far a document's loading has come: [meshed] volumes of [of], null while they are still being made. */
data class Loading(val meshed: Int, val of: Int?) {
    /** The share done, 0 to 1, or null while there is nothing yet to count. */
    val share: Float? get() = of?.takeIf { it > 0 }?.let { meshed.toFloat() / it }
}

/** How the volumes [feature] of the part being edited acts on changed with edits elsewhere; null where they did not. */
internal fun Session.targetChangeOf(feature: FeatureId): TargetChange? = targetsBefore[active]?.changeOf(feature, evaluation)

/**
 * [held], what each part's features acted on before edits elsewhere, after the edit that made [shown] into [next]. A
 * part evaluated as it was holds what it held: each of a large file's parts was looked over again at each step, and
 * each looked up by its id, boxed, in maps of every part (the RC buggy's 642, 2026-11-20).
 */
private fun targetsAfter(held: Map<PartId, TargetsBefore>, shown: Evaluated, next: Evaluated): Map<PartId, TargetsBefore> {
    val after = HashMap<PartId, TargetsBefore>()
    for ((id, before) in held) {
        val was = shown.resultOf(id)
        if (was != null && was === next.resultOf(id)) after[id] = before
    }
    for ((id, now) in next.parts) {
        val was = shown.resultOf(id)
        if (was == null || was === now) continue
        val moved = (held[id] ?: TargetsBefore()).after(was.part, was.evaluation, now.part, now.evaluation)
        if (!moved.isEmpty()) after[id] = moved
    }
    return after
}

/**
 * Each part of [proposed] that is not the part of [before] it replaces, with that part: found where it stood first, as
 * an edit keeps the parts' order, and by its id only where it moved, never by a map of every part made for each
 * document (the RC buggy's 642 at each step of a drag, 2026-11-20). A part new to [proposed] is not among them.
 */
private fun changedParts(before: Document, proposed: Document): List<Pair<Part, Part>> = proposed.parts.indices.mapNotNull { at ->
    val next = proposed.parts[at]
    val was = before.parts.getOrNull(at)?.takeIf { it === next || it.id == next.id } ?: before.partsById[next.id]
    was?.takeIf { it !== next }?.let { it to next }
}

/** This evaluation as a mirror image shows it, where [reflected]; else as it is. */
private fun Evaluation.reflectedWhere(reflected: Boolean): Evaluation = if (reflected) movedBy(MIRROR_IMAGE) else this

/** Measures, on the engine's thread, the faces of [parts] that stand for those [picked], by body and name. */
private fun measurePicked(parts: Collection<Session.PartResult>, picked: List<Pair<String, FaceName>>) {
    for ((body, name) in picked) {
        for (part in parts) part.scene.body(body)?.mesh?.faces?.firstOrNull { it.face.name == name }?.face?.areaMoments()
    }
}

/**
 * Every source one of [bodies] is moved from keeps the mesh it had in [kept] among [sources], for the next edit to move
 * again, however this one found the body's own mesh: kept as it was, a source not asked for would be lost (report 551).
 */
private fun keepSources(bodies: Collection<Body>, kept: (Body) -> BodyMesh?, sources: MutableMap<Body, BodyMesh>) =
    bodies.forEach { body -> body.motion?.source?.let { source -> kept(source)?.let { sources.getOrPut(source) { it } } } }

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
private fun meshOf(body: Body, previous: BodyMesh? = null, passing: Boolean = false): Pair<BodyMesh, List<Problem>> {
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

/**
 * [this], made before, for [placed], a part of [next] by its place among them, where it stands for it: as it is, or
 * reshown where only how the part is named and coloured changed; null where the part is made anew.
 */
private fun Session.PartResult.keptFor(
    next: Document,
    placed: IndexedValue<Part>,
    dragging: Boolean,
    across: Map<SnapLink, SnapLink> = emptyMap(),
): Session.PartResult? {
    val (index, part) = placed
    if (!standsFor(next, part, dragging, across)) return null
    return if ((this.part === part || this.part == part) && colours == index) this else reshown(this, part, index)
}

/**
 * Whether this result stands for [part] of [next] as made: a part renamed, moved to another assembly or coloured anew as
 * parts before it come and go is made as it was, shown again from what it made, never evaluated or meshed again. Compared
 * as the very part first: each of a large file's parts was copied to compare at each step of a drag. Its links, those to
 * other parts as [across] reads them, are as they were.
 */

private fun Session.PartResult.standsFor(next: Document, part: Part, dragging: Boolean, across: Map<SnapLink, SnapLink>): Boolean =
    !reflected && shared == next.parametersAbove(part.id) && (dragging || atRest) && links == next.linksReadBy(part.id, across) &&
        (this.part === part || this.part.copy(name = part.name, assembly = part.assembly) == part)

/** [this] result with the sketches of [sketched] over its own, standing for the part it was made of. */
private fun Session.PartResult.withSketchesOf(sketched: Session.PartResult) = withSketchesOf(sketched.evaluation)

private fun Session.PartResult.withSketchesOf(sketched: Evaluation) = withEvaluation(evaluation.withSketchesOf(sketched))

/**
 * [body]'s mesh where it is another body moved rigidly ([Body.motion]), as an element moved or a file's solid placed
 * is: that body's mesh, from [sources], meshed for this evaluation, or [kept] from the last, moved. Its source is
 * meshed once however many times and wherever it is placed. Null where it is not moved, or its source has a face
 * the mesher refuses, which its own meshing names.
 */
private fun movedMeshOf(body: Body, kept: (Body) -> BodyMesh?, sources: MutableMap<Body, BodyMesh>): BodyMesh? {
    val source = body.motion?.source ?: return null
    val mesh = sources[source] ?: kept(source) ?: return null
    sources[source] = mesh
    return mesh.movedTo(body)
}

/**
 * What holds of each part [made], else what held of it before, [held]: [made] itself where every part holds, as it does
 * but beside a failure. A part's result held before holds still, and is not looked over again: each result taken in looked
 * over every part's every outcome (the RC buggy's 642, at each step of a chamfer edited, 2026-11-20).
 */
private fun heldGood(made: Map<PartId, Session.PartResult>, held: Map<PartId, Session.PartResult>): Map<PartId, Session.PartResult> {
    // Each result says once whether it holds: only one that does not is looked up in what held, its id boxed.
    fun holds(id: PartId, now: Session.PartResult) = now.holds || held[id] === now
    if (made.all { (id, now) -> holds(id, now) }) return made
    return made.mapNotNull { (id, now) -> (if (holds(id, now)) now else held[id])?.let { id to it } }.toMap()
}

/** [next] with the numbers [result] solved links to written in, of parts and of their places; [next] itself where it solved none. */
private fun solvedIn(next: Document, result: Evaluated): Document = partsSolvedIn(next, result).let {
    result.placing?.placed?.placedIn(it)
        ?: it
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
 * element keeps all it holds and where it stands (owner report 487), a locked volume itself and its sketches, and a
 * locked part all it holds and where it stands (owner, 2026-11-20). Null where it changes nothing locked.
 */
private fun Document.lockedBy(changed: List<Pair<Part, Part>>, proposed: Document): LockedThing? =
    changed.firstNotNullOfOrNull { (was, next) -> was.lockedChanged(next) } ?: lockedPartChanged(proposed)

/**
 * Where [evaluated] shares its first volumes with [previous]'s evaluation ([leadSharedWith]), as an edit of a later
 * step leaves them: what [previous] found of those, carried on, and the volumes after them, which alone are meshed
 * and painted anew. So an edit of the last of many volumes costs what that one does. Null where they share none, or
 * where what is found of a volume is not its own alone, as the material one is given, the palette or a mirror image.
 */
private fun carriedOn(
    evaluated: Evaluation,
    colours: Int,
    dragging: Boolean,
    previous: Session.PartResult?,
    reflected: Boolean,
): VolumesCarried? {
    if (previous == null || reflected || previous.reflected) return null
    if (previous.colours != colours || evaluated.materials.isNotEmpty() || previous.evaluation.materials.isNotEmpty()) return null
    val shared = evaluated.bodies.leadSharedWith(previous.evaluation.bodies)?.takeIf { it.count > 0 }
    return shared?.let { previous.leadOf(it.count) }?.takeIf { dragging || !it.passing }?.let { lead ->
        val replaced = checkNotNull(shared).replaced.associateWithTo(LinkedHashMap()) { evaluated.bodies.getValue(it) }
        val was = shared.replaced.map { previous.evaluation.bodies.getValue(it) }
        VolumesCarried(lead, shared.after, HashMap(previous.meshes.sources), replaced, was)
    }
}

/** The box round [bodies], found side by side without a box made for each: null where there are none. */
private fun boundsOf(bodies: List<SceneBody>): Aabb? {
    if (bodies.isEmpty()) return null
    val low = DoubleArray(3) { Double.POSITIVE_INFINITY }
    val high = DoubleArray(3) { Double.NEGATIVE_INFINITY }
    for (at in bodies.indices) {
        val box = bodies[at].body.bounds
        low[0] = minOf(low[0], box.min.x)
        low[1] = minOf(low[1], box.min.y)
        low[2] = minOf(low[2], box.min.z)
        high[0] = maxOf(high[0], box.max.x)
        high[1] = maxOf(high[1], box.max.y)
        high[2] = maxOf(high[2], box.max.z)
    }
    return Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2]))
}

/** Whether this lies inside [box] clear of each of its sides: taken out of what [box] bounds, it leaves [box] as it is. */
private fun Aabb.clearInside(box: Aabb): Boolean =
    listOf(min.x - box.min.x, min.y - box.min.y, min.z - box.min.z, box.max.x - max.x, box.max.y - max.y, box.max.z - max.z).all {
        it > 0.0
    }

/**
 * What [carriedOn] carries on: what was found of the volumes shared, [lead], those of them an edit [replaced] in their
 * places, which [was] there before, and the volumes [after] them.
 */
private class VolumesCarried(
    val lead: Session.Lead,
    val after: Map<BodyId, Body>,
    val sources: HashMap<Body, BodyMesh>,
    val replaced: Map<BodyId, Body>,
    val was: List<Body>,
) {
    /** The volumes made anew here: those replaced, then those after the lead. */
    val bodies: Map<BodyId, Body> = if (replaced.isEmpty()) after else LinkedHashMap(replaced).apply { putAll(after) }
}

// This mirror image, kept where [source] is made as it was, the values above it the same, and it is coloured [index].
private fun Session.PartResult.imageKeptFor(next: Document, source: Part, index: Int, dragging: Boolean): Session.PartResult? =
    takeIf { reflected && shared == next.parametersAbove(source.id) && (dragging || atRest) && part == source && colours == index }
