package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.exchange.step.Colour
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Problem
import dittocad.numbers.Message
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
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
class Session(document: Document, title: String, place: String? = null, private val evaluations: Evaluations = EvaluateNow) {
    /** A document of [part] alone. */
    constructor(part: Part, title: String, place: String? = null, evaluations: Evaluations = EvaluateNow) :
        this(Document.of(part), title, place, evaluations)

    /** The language the document's code features are written in. */
    val scripts = KotlinScripts()
    private val evaluator = Evaluator(scripts = scripts)
    private val tessellator = Tessellator(CHORD_TOLERANCE)

    // There is no element outside a part: a document without one gets an empty part to work in.
    private val opened = if (document.parts.isEmpty()) document.addingPart(firstPartName(document)).first else document

    var document: Document by mutableStateOf(opened)
        private set
    var title: String by mutableStateOf(title)
        private set
    var place: String? by mutableStateOf(place)
        private set
    private var saved: Document by mutableStateOf(opened)

    /** The part edits of a part change: the one being edited, or the one last edited while the document is looked at whole. */
    var active: PartId by mutableStateOf(opened.parts.first().id)
        internal set

    /** The part being edited, or the one last edited while the document is looked at as a whole. */
    val part: Part get() = document.parts.firstOrNull { it.id == active } ?: document.parts.first()

    /** Whether the document has changed since it was opened or last saved; undoing back to that state counts as unchanged. */
    val dirty: Boolean get() = document != saved
    private var evaluated: Evaluated by mutableStateOf(evaluate(opened, previous = null))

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

    // The document as it was when a drag began: everything the drag changes is one edit, undone at once.
    private var gestureStart: Document? = null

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

    /** Starts a drag that changes the document as it goes; [endGesture] makes all it changed one edit. */
    fun beginGesture() {
        gestureStart = document
    }

    /** Puts the document back as it was when the drag began, the drag still under way: it has come back where it started. */
    fun backToGestureStart() {
        gestureStart?.takeIf { it != document }?.let(::show)
    }

    /** Ends the drag [beginGesture] started: what it changed becomes one edit that can be undone. */
    fun endGesture() {
        val start = gestureStart ?: return
        gestureStart = null
        if (document != start) {
            past = (past + start).takeLast(HISTORY)
            future = emptyList()
        }
    }

    val view = PartView(this)

    private var past: List<Document> by mutableStateOf(emptyList())
    private var future: List<Document> by mutableStateOf(emptyList())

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

    /** What undoing would undo, the next first, each in a few words; as many as a list of them shows. */
    val undoSteps: List<String>
        get() = past.indices.reversed().take(STEPS_LISTED).map { at -> changeBetween(past[at], past.getOrNull(at + 1) ?: document) }

    /** What redoing would redo, the next first, each in a few words; as many as a list of them shows. */
    val redoSteps: List<String>
        get() = future.indices.reversed().take(STEPS_LISTED).map { at -> changeBetween(future.getOrNull(at + 1) ?: document, future[at]) }

    /** Undoes the last [steps] edits, as many as there are at most. */
    fun undo(steps: Int = 1) {
        linkOffer = null
        val count = steps.coerceAtMost(past.size).takeIf { it > 0 } ?: return
        val back = past.takeLast(count)
        future = (future + document + back.drop(1).reversed()).takeLast(HISTORY)
        past = past.dropLast(count)
        show(back.first())
    }

    /** Redoes the next [steps] edits undone, as many as there are at most. */
    fun redo(steps: Int = 1) {
        linkOffer = null
        val count = steps.coerceAtMost(future.size).takeIf { it > 0 } ?: return
        val ahead = future.takeLast(count).reversed()
        past = (past + document + ahead.dropLast(1)).takeLast(HISTORY)
        future = future.dropLast(count)
        show(ahead.last())
    }

    /** Makes [next] the document, as one edit that can be undone. */
    fun changeDocument(next: Document) = edit(next)

    /**
     * What [element] of [part] looks like while it is edited in place: its own result, before the features around it act
     * on it, with every body made outside it as the part has it. Null is the part itself. With [operation], what that
     * operation changed as it left it; with [tool], that operation's tool volume too.
     */
    fun sceneFor(element: ElementId?, operation: FeatureId? = null, tool: FeatureId? = null): Scene {
        val scene = when {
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
                ?: sceneBody(id, body, meshOf(body).first, colourOf(id), evaluation)
        }
        val around = scene.bodies.filter { BodyId(it.id) !in own }
        return Scene(drawn + around)
    }

    /**
     * The tool volume of [feature], an operation of the part being edited, as the viewport draws it, under an id of its
     * own ([TOOL]): green for an add, red for a cut or an intersection, as the elements panel marks them; null where it
     * has none.
     */
    private fun toolOf(feature: FeatureId): SceneBody? {
        val tools = resultOf(active).tools
        tools[feature]?.let { return it }
        val body = evaluation.tools[feature] ?: return null
        val adds = part.featureOrNull(feature)?.definition?.operation is Operation.Add
        return SceneBody(TOOL + feature.value, body, meshOf(body).first, if (adds) ADD_COLOUR else TOOL_COLOUR)
            .also { tools[feature] = it }
    }

    private fun inPlace(element: ElementId): Scene {
        val inside = part.within(element)
        val own = evaluation.elementBodies[element].orEmpty()
        val around = scene.bodies.filter {
            part.features.firstOrNull { feature -> feature.id == BodyId(it.id).creator }?.element !in inside
        }
        val drawn = own.map { (id, body) ->
            scene.body(id.value)?.takeIf { it.body === body }
                ?: sceneBody(id, body, meshOf(body).first, colourOf(id), evaluation)
        }
        return Scene(drawn + around)
    }

    /**
     * [body] as the view draws it: in the colours [evaluation] gives it, as a file gives its solids theirs, and where it
     * gives none in [palette], the view's own.
     */
    private fun sceneBody(id: BodyId, body: Body, mesh: BodyMesh, palette: Rgb, evaluation: Evaluation): SceneBody {
        val colours = evaluation.colours[id]
        return SceneBody(
            id.value,
            body,
            mesh,
            colours?.body?.let(::rgbOf) ?: palette,
            colours?.faces.orEmpty().mapValues {
                rgbOf(it.value)
            },
        )
    }

    private fun rgbOf(colour: Colour) = Rgb(colour.red, colour.green, colour.blue)

    private fun colourOf(body: BodyId) = PALETTE[
        (colourStart + evaluation.bodies.keys.indexOf(body).coerceAtLeast(0)) %
            PALETTE.size,
    ]

    // Each part's colours start further along the palette, so parts side by side tell apart.
    private val colourStart: Int get() = document.parts.indexOfFirst { it.id == active }.coerceAtLeast(0)

    /**
     * Whether what was just made failed as it was made, before anything else changed: then it is not kept, as if never
     * made, nothing to redo, what was picked picked again, and why it failed said in the heads-up (report 308). A
     * value typed into it that fails is kept, the user's to fix.
     */
    internal fun refusedMaking(): Boolean {
        val just = making?.takeIf { it.into === document } ?: return false
        val problem = (evaluation.outcomes[just.feature] as? FeatureOutcome.Failed)?.problem ?: return false
        making = null
        made = null
        val before = past.lastOrNull() ?: return false
        past = past.dropLast(1)
        view.select(just.from)
        view.refused = problem
        show(before)
        return true
    }

    /** Marks the document as it is now as saved, in the file [title] at [place]. */
    fun markSaved(title: String, place: String?) {
        saved = document
        this.title = title
        this.place = place
    }

    private fun edit(proposed: Document) {
        // What changes nothing is no edit, and nothing to undo.
        if (proposed == document) return
        val next = releasing(proposed)
        linkOffer = null
        // The value typed into what was just made, before anything else changed, is part of making it.
        val valuing = made === document && view.opening?.let { valuesOnly(it.feature, next) } == true
        made = null
        making = null
        if (gestureStart == null && !valuing) {
            past = (past + document).takeLast(HISTORY)
            future = emptyList()
        }
        show(next)
    }

    private fun show(next: Document) {
        document = next
        if (next.parts.none { it.id == active }) active = next.parts.first().id
        val asked = ++revision
        val before = evaluated
        evaluating = true
        evaluations.run({ evaluate(next, before) }) { result ->
            if (asked != revision) return@run
            evaluated = result
            evaluating = false
            if (refusedMaking()) return@run
            view.follow()
            // What links made by snapping hold moves to where their places are now, as one with the edit that moved
            // them; bounded, so links that chase each other stop.
            val followed = linksFollowed()
            follows = if (followed != null && follows < document.snapLinks.size) follows + 1 else 0
            if (followed != null && follows > 0) show(followed)
        }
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

    /** What evaluating part [part] found, and its bodies as the viewport draws them. */
    fun resultOf(part: PartId): PartResult = evaluated.parts[part] ?: unevaluated

    // A part not evaluated yet, as one just added is until its result comes: nothing in it is known.
    private val unevaluated by lazy { PartResult(Part(), emptyList(), Evaluator().evaluate(Part()), Scene(emptyList())) }

    /**
     * [body]'s mesh for the view, and why any face of it, made by [feature], could not be meshed: such a face is left out of
     * the view, the rest drawn, and the window goes on, where one face the mesher refuses once stopped it.
     */
    private fun meshOf(body: Body, feature: FeatureId? = null): Pair<BodyMesh, List<Problem>> = when (val whole = tessellator.mesh(body)) {
        is Outcome.Done -> whole.value to emptyList()
        is Outcome.Failed -> {
            val faces = body.faces.map { face -> face to tessellator.mesh(Body(listOf(face))) }
            val drawn = faces.mapNotNull { (_, mesh) -> (mesh as? Outcome.Done)?.value }
            val refused = faces.mapNotNull { (face, mesh) ->
                (mesh as? Outcome.Failed)?.failure?.let { failure ->
                    Problem(
                        Message.of("${face.name} cannot be drawn: ") + failure.said,
                        feature,
                        at = failure.at,
                        faces = listOf(face.name),
                    )
                }
            }
            BodyMesh(drawn.flatMap { it.faces }, drawn.flatMap { it.edges }.distinctBy { it.edge }) to refused
        }
    }

    /** Evaluates every part of [next], taking from [previous] the result of each part neither it nor the document's parameters changed. */
    private fun evaluate(next: Document, previous: Evaluated?): Evaluated {
        val start = TimeSource.Monotonic.markNow()
        val parts = next.parts.mapIndexed { index, part ->
            val kept = previous?.parts?.get(part.id)?.takeIf { it.part == part && it.shared == next.parameters && it.colours == index }
            part.id to (kept ?: evaluatePart(next, part, index, previous?.parts?.get(part.id)))
        }.toMap()
        return Evaluated(parts, start.elapsedNow())
    }

    /**
     * Evaluates [part] of [document], its bodies coloured from [colours] along the palette; a body the evaluator hands
     * back as it was in [previous], unchanged by the edit, keeps the mesh it had there and the faces it could not draw,
     * so an edit meshes only what it changed.
     */
    private fun evaluatePart(document: Document, part: Part, colours: Int, previous: PartResult? = null): PartResult {
        val evaluated = evaluator.evaluate(document, part.id)
        val before = previous?.meshes.orEmpty()
        val meshes = evaluated.bodies.entries.associate { (id, body) -> body to (before[body] ?: meshOf(body, id.creator)) }
        val scene = Scene(
            evaluated.bodies.entries.mapIndexed { index, (id, body) ->
                sceneBody(id, body, meshes.getValue(body).first, PALETTE[(colours + index) % PALETTE.size], evaluated)
            },
        )
        val refused = meshes.values.flatMap { it.second }
        return PartResult(part, document.parameters, evaluated.withProblems(refused), scene, colours, meshes)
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
        /** Each body's mesh, with the problems of the faces it could not draw, for the next evaluation to keep. */
        internal val meshes: Map<Body, Pair<BodyMesh, List<Problem>>> = emptyMap(),
    ) {
        internal val inPlace = HashMap<ElementId, Scene>()
        internal val inOperation = HashMap<FeatureId, Scene>()
        internal val tools = HashMap<FeatureId, SceneBody>()
    }

    /** Every part's result, and how long the run that made them took. */
    private class Evaluated(val parts: Map<PartId, PartResult>, val time: Duration)

    companion object {
        /** The meshes' chord tolerance in millimetres: how far a drawn surface may stray from the exact one. */
        const val CHORD_TOLERANCE = 0.02

        // Edits kept for undo, and undone ones kept for redo.
        private const val HISTORY = 200

        /** What starts the id of an operation's tool volume in its edit context's scene. */
        const val TOOL = "tool:"

        // The colours of a tool volume, painted see-through: a cut's or an intersection's, and an add's, the elements
        // panel's colour for what adds.
        private val TOOL_COLOUR = Rgb(220, 80, 80)
        private val ADD_COLOUR = Rgb(159, 217, 168)

        // How many steps the lists under undo and redo show.
        private const val STEPS_LISTED = 20
        private val PALETTE = listOf(Rgb(122, 162, 210), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))

        /** The first of "Part 1", "Part 2" and on that no part of [document] is called. */
        fun firstPartName(document: Document): String =
            generateSequence(1) { it + 1 }.map { "$PART_NAME $it" }.first { name -> document.parts.none { it.name == name } }
    }
}

/** What a part is called until the user names it, numbered. */
const val PART_NAME = "Part"

/** Code typed over a code volume's [source] and not run: it holds while the volume's code is still that [source]. */
data class CodeDraft(val source: String, val value: TextFieldValue)
