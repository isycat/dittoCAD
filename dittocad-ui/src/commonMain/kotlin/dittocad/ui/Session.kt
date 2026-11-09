package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * One open part and what the user is doing with it. Every edit makes a new document and evaluates it, and can be
 * undone; how the part is looked at and what is picked is its [view]. A part opened from or saved to a file the
 * platform can find again keeps that file's [place]. Edits are evaluated by [evaluations], off the UI thread where the
 * platform has a way: the document changes at once, and the last result stays shown until the edit's own comes. The
 * state is Compose state, so whatever reads it redraws when it changes, whoever changed it.
 */
class Session(document: Part, title: String, place: String? = null, private val evaluations: Evaluations = EvaluateNow) {
    /** The language the part's code features are written in. */
    val scripts = KotlinScripts()
    private val evaluator = Evaluator(scripts = scripts)
    private val tessellator = Tessellator(CHORD_TOLERANCE)

    var document: Part by mutableStateOf(document)
        private set
    var title: String by mutableStateOf(title)
        private set
    var place: String? by mutableStateOf(place)
        private set
    private var saved: Part by mutableStateOf(document)

    /** Whether the part has changed since it was opened or last saved; undoing back to that state counts as unchanged. */
    val dirty: Boolean get() = document != saved
    private var evaluated: Evaluated by mutableStateOf(evaluate(document))

    val evaluation: Evaluation get() = evaluated.evaluation
    val scene: Scene get() = evaluated.scene

    /** How long evaluating the document and meshing its bodies took, measured on the last edit. */
    val evaluationTime: Duration get() = evaluated.time

    /** Whether the document's latest edit is still being evaluated; [evaluation] is the one before it until then. */
    var evaluating: Boolean by mutableStateOf(false)
        private set

    // The number of the latest edit: a result for an earlier one is never shown.
    private var revision = 0

    // The document as it was when a drag began: everything the drag changes is one edit, undone at once.
    private var gestureStart: Part? = null

    /** Whether code volumes offer their top-level vals' values as controls, as well as their parameters'. */
    var offerValues: Boolean by mutableStateOf(true)

    /** Starts a drag that changes the part as it goes; [endGesture] makes all it changed one edit. */
    fun beginGesture() {
        gestureStart = document
    }

    /** Puts the part back as it was when the drag began, the drag still under way: it has come back where it started. */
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

    private var past: List<Part> by mutableStateOf(emptyList())
    private var future: List<Part> by mutableStateOf(emptyList())

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun undo() {
        val previous = past.lastOrNull() ?: return
        future = (future + document).takeLast(HISTORY)
        past = past.dropLast(1)
        show(previous)
    }

    fun redo() {
        val next = future.lastOrNull() ?: return
        past = (past + document).takeLast(HISTORY)
        future = future.dropLast(1)
        show(next)
    }

    /** Makes [next] the document, as one edit that can be undone. */
    fun change(next: Part) = edit(next)

    /** Changes [feature] as [change] says: its name, definition, priority or whether it is suppressed. */
    fun update(feature: FeatureId, change: (Feature) -> Feature) = edit(document.updating(feature, change))

    /**
     * What [element] looks like while it is edited in place: its own result, before the features around it act on it,
     * with every body made outside it as the part has it. Null is the part itself.
     */
    fun sceneFor(element: ElementId?): Scene = if (element == null) scene else evaluated.inPlace.getOrPut(element) { inPlace(element) }

    private fun inPlace(element: ElementId): Scene {
        val inside = document.within(element)
        val own = evaluation.elementBodies[element].orEmpty()
        val around = scene.bodies.filter {
            document.features.firstOrNull { feature -> feature.id == BodyId(it.id).creator }?.element !in
                inside
        }
        val drawn = own.map { (id, body) ->
            scene.bodies.firstOrNull { it.id == id.value && it.body === body }
                ?: SceneBody(id.value, body, tessellator.mesh(body).orThrow(), colourOf(id))
        }
        return Scene(drawn + around)
    }

    private fun colourOf(body: BodyId) = PALETTE[evaluation.bodies.keys.indexOf(body).coerceAtLeast(0) % PALETTE.size]

    /** Marks the document as it is now as saved, in the file [title] at [place]. */
    fun markSaved(title: String, place: String?) {
        saved = document
        this.title = title
        this.place = place
    }

    private fun edit(next: Part) {
        // What changes nothing is no edit, and nothing to undo.
        if (next == document) return
        if (gestureStart == null) {
            past = (past + document).takeLast(HISTORY)
            future = emptyList()
        }
        show(next)
    }

    private fun show(next: Part) {
        document = next
        val asked = ++revision
        evaluating = true
        evaluations.run({ evaluate(next) }) { result ->
            if (asked == revision) {
                evaluated = result
                evaluating = false
                view.follow()
            }
        }
    }

    private fun evaluate(next: Part): Evaluated {
        val start = TimeSource.Monotonic.markNow()
        val evaluation = evaluator.evaluate(next)
        val scene = Scene(
            evaluation.bodies.entries.mapIndexed { index, (id, body) ->
                SceneBody(id.value, body, tessellator.mesh(body).orThrow(), PALETTE[index % PALETTE.size])
            },
        )
        return Evaluated(evaluation, scene, start.elapsedNow())
    }

    /** An evaluation and its scene, with each element's scene for editing in place made when it is first wanted: one per element at most. */
    private class Evaluated(val evaluation: Evaluation, val scene: Scene, val time: Duration) {
        val inPlace = HashMap<ElementId, Scene>()
    }

    companion object {
        /** The meshes' chord tolerance in millimetres: how far a drawn surface may stray from the exact one. */
        const val CHORD_TOLERANCE = 0.02

        // Edits kept for undo, and undone ones kept for redo.
        private const val HISTORY = 200
        private val PALETTE = listOf(Rgb(122, 162, 210), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))
    }
}
