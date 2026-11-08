package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.code.checked
import dittocad.model.code.controlsOf
import dittocad.model.code.parseProgram
import dittocad.model.code.withControl
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.units.Quantity
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/**
 * One open part and what the user is doing with it. Every edit makes a new document and evaluates it, and can be
 * undone; the state is Compose state, so whatever reads it redraws when it changes, whoever changed it.
 */
class Session(document: Document, val title: String) {
    private val evaluator = Evaluator()
    private val tessellator = Tessellator(CHORD_TOLERANCE)

    var document: Document by mutableStateOf(document)
        private set
    var evaluation: Evaluation by mutableStateOf(evaluator.evaluate(document))
        private set
    var scene: Scene by mutableStateOf(sceneOf(evaluation))
        private set
    var camera: Camera by mutableStateOf(framing(scene))
    var selection: List<FaceKey> by mutableStateOf(emptyList())
        private set

    private var past: List<Document> by mutableStateOf(emptyList())
    private var future: List<Document> by mutableStateOf(emptyList())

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

    fun frameAll() {
        camera = framing(scene)
    }

    fun setParameter(name: String, expression: String) = edit(document.withParameter(name, expression))

    fun setCode(feature: FeatureId, source: String) = edit(
        document.updating(feature) {
            it.copy(definition = FeatureDefinition.Code(source))
        },
    )

    /** Sets a literal of a feature's program through its control, keeping the rest of the source as written. */
    fun setControl(feature: FeatureId, control: String, value: Quantity) {
        val program = checked { parseProgram(sourceOf(feature)) }.valueOrNull() ?: return
        setCode(feature, program.withControl(control, value))
    }

    fun controls(feature: FeatureId) = (document.feature(feature).definition as? FeatureDefinition.Code)
        ?.let { checked { parseProgram(it.source) }.valueOrNull() }
        ?.let(::controlsOf)
        .orEmpty()

    /** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
    fun toggleExclude(feature: FeatureId, body: BodyId) = edit(
        document.updating(feature) { current ->
            val extrude = current.definition as FeatureDefinition.Extrude
            val targets = (extrude.operation as ExtrudeOperation.Cut).targets
            val excluded = if (body in targets.exclude) targets.exclude - body else targets.exclude + body
            current.copy(definition = extrude.copy(operation = ExtrudeOperation.Cut(targets.copy(exclude = excluded))))
        },
    )

    fun select(key: FaceKey?, adding: Boolean = false) {
        selection = when {
            key == null -> emptyList()
            adding -> if (key in selection) selection - key else selection + key
            else -> listOf(key)
        }
    }

    private fun sourceOf(feature: FeatureId) = (document.feature(feature).definition as FeatureDefinition.Code).source

    private fun edit(next: Document) {
        past = (past + document).takeLast(HISTORY)
        future = emptyList()
        show(next)
    }

    private fun show(next: Document) {
        document = next
        evaluation = evaluator.evaluate(next)
        scene = sceneOf(evaluation)
        selection = selection.mapNotNull { key -> scene.faces.firstOrNull { it.body == key.body && it.face.name == key.face.name } }
    }

    private fun sceneOf(evaluation: Evaluation) = Scene(
        evaluation.bodies.entries.mapIndexed { index, (id, body) ->
            SceneBody(id.value, body, tessellator.mesh(body).orThrow(), PALETTE[index % PALETTE.size])
        },
    )

    companion object {
        /** The meshes' chord tolerance in millimetres: how far a drawn surface may stray from the exact one. */
        const val CHORD_TOLERANCE = 0.02

        // Edits kept for undo, and undone ones kept for redo.
        private const val HISTORY = 200
        private val PALETTE = listOf(Rgb(122, 162, 210), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))

        // What an empty part frames: a 100 mm cube about the origin.
        private const val EMPTY_HALF = 50.0
        private val EMPTY = Aabb(Vec3(-EMPTY_HALF, -EMPTY_HALF, -EMPTY_HALF), Vec3(EMPTY_HALF, EMPTY_HALF, EMPTY_HALF))

        private fun framing(scene: Scene) = Camera.framing(scene.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union) ?: EMPTY)
    }
}
