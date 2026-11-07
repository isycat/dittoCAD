package dittocad.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
 * The open model and what the user is doing with it. Every edit makes a new document and evaluates it; the state is
 * Compose state, so whatever reads it redraws when it changes, whoever changed it.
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
    var commandBoxOpen: Boolean by mutableStateOf(false)

    val keymap = Keymap()
    val commands: List<Command> = Commands.STANDARD

    /** Runs the command [keys] are bound to, if one is and it is available; returns whether one ran. */
    fun runKeys(keys: String): Boolean = keymap.commandFor(keys)?.let(::runCommand) ?: false

    /** Runs command [id] if it is available; returns whether it ran. */
    fun runCommand(id: String): Boolean {
        val command = commands.firstOrNull { it.id == id }?.takeIf { it.available(this) } ?: return false
        command.run(this)
        return true
    }

    fun frameAll() {
        camera = framing(scene)
    }

    fun setParameter(name: String, expression: String) = replace(document.withParameter(name, expression))

    fun setCode(feature: FeatureId, source: String) = replace(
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
    fun toggleExclude(feature: FeatureId, body: BodyId) = replace(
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

    private fun replace(next: Document) {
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

    private companion object {
        const val CHORD_TOLERANCE = 0.02
        val PALETTE = listOf(Rgb(122, 162, 210), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))

        fun framing(scene: Scene) = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    }
}
