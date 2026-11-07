package dittocad.app

import dittocad.kernel.mesh.Tessellator
import dittocad.model.code.controlsOf
import dittocad.model.code.parseProgram
import dittocad.model.code.withControl
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.units.Quantity
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/** The open model and what the user is doing with it. Every edit makes a new document and evaluates it. */
class Session(document: Document) {
    private val evaluator = Evaluator()
    private val tessellator = Tessellator(CHORD_TOLERANCE)

    var document: Document = document
        private set
    var evaluation: Evaluation = evaluator.evaluate(document)
        private set
    var scene: Scene = sceneOf(evaluation)
        private set
    var camera: Camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    var selection: List<FaceKey> = emptyList()
    var commandBoxOpen: Boolean = false
    val keymap = Keymap()
    val commands: List<Command> = STANDARD_COMMANDS

    /** Runs the command [keys] are bound to, if any and available; returns whether one ran. */
    fun runKeys(keys: String): Boolean {
        val command = keymap.commandFor(keys)?.let { id -> commands.firstOrNull { it.id == id } } ?: return false
        if (!command.available(this)) return false
        command.run(this)
        version++
        return true
    }

    fun frameAll() {
        camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    }

    /** Bumps on every change, so a view can tell it must redraw. */
    var version: Int = 0
        private set

    fun setParameter(name: String, expression: String) = replace(document.withParameter(name, expression))

    fun setCode(feature: FeatureId, source: String) =
        replace(document.updating(feature) { it.copy(definition = FeatureDefinition.Code(source)) })

    /** Sets a literal of a feature's program through its control, keeping the rest of the source as written. */
    fun setControl(feature: FeatureId, control: String, value: Quantity) {
        val source = (document.feature(feature).definition as FeatureDefinition.Code).source
        setCode(feature, parseProgram(source).withControl(control, value))
    }

    fun controls(feature: FeatureId) = (document.feature(feature).definition as? FeatureDefinition.Code)
        ?.let { runCatching { controlsOf(parseProgram(it.source)) }.getOrDefault(emptyList()) }
        .orEmpty()

    /** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
    fun toggleExclude(feature: FeatureId, body: BodyId) = replace(
        document.updating(feature) { current ->
            val extrude = current.definition as FeatureDefinition.Extrude
            val cut = extrude.operation as ExtrudeOperation.Cut
            val excluded = if (body in cut.targets.exclude) cut.targets.exclude - body else cut.targets.exclude + body
            current.copy(
                definition = extrude.copy(
                    operation = ExtrudeOperation.Cut(TargetScope(cut.targets.mode, cut.targets.include, excluded)),
                ),
            )
        },
    )

    fun select(key: FaceKey?, adding: Boolean = false) {
        selection = when {
            key == null -> emptyList()
            adding -> if (key in selection) selection - key else selection + key
            else -> listOf(key)
        }
        version++
    }

    private fun replace(next: Document) {
        document = next
        evaluation = evaluator.evaluate(next)
        scene = sceneOf(evaluation)
        val faces = scene.faces.toSet()
        selection =
            selection.mapNotNull { key -> faces.firstOrNull { it.body == key.body && it.face.name == key.face.name } }
        version++
    }

    private fun sceneOf(evaluation: Evaluation) = Scene(
        evaluation.bodies.entries.mapIndexed { index, (id, body) ->
            SceneBody(id.value, body, tessellator.mesh(body).orThrow(), PALETTE[index % PALETTE.size])
        },
    )

    private companion object {
        const val CHORD_TOLERANCE = 0.02
        val PALETTE = listOf(Rgb(122, 162, 210), Rgb(196, 150, 110), Rgb(140, 190, 140), Rgb(180, 140, 190))
    }
}
