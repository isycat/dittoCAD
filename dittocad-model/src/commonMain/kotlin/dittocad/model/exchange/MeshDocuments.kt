package dittocad.model.exchange

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.exchange.mesh.MeshFineness
import dittocad.exchange.mesh.MeshSolid
import dittocad.exchange.mesh.MeshUnit
import dittocad.exchange.mesh.ObjExport
import dittocad.exchange.mesh.SolidMesh
import dittocad.exchange.mesh.StlExport
import dittocad.exchange.mesh.ThreeMfExport
import dittocad.exchange.step.StepException
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.evaluateExpression
import kotlinx.serialization.Serializable
import kotlin.math.PI

/** The mesh forms a document's volumes are written in for printing, each with its file's extension. */
@Serializable
enum class MeshForm(val extension: String) { STL("stl"), THREE_MF("3mf"), OBJ("obj") }

/**
 * How finely volumes are meshed, as a printer's slicer wants them: three steps from coarse to fine, each a surface
 * deviation in millimetres and a normal angle in degrees, or the user's own values.
 */
@Serializable
enum class MeshDetail(val title: String, val deviation: Double, val angle: Double) {
    LOW("Low", COARSE_DEVIATION, COARSE_ANGLE),
    MEDIUM("Medium", MEDIUM_DEVIATION, MEDIUM_ANGLE),
    HIGH("High", FINE_DEVIATION, FINE_ANGLE),
    CUSTOM("Custom", MEDIUM_DEVIATION, MEDIUM_ANGLE),
}

// Each step a quarter of the last's deviation in millimetres and half its angle in degrees; Custom starts at Medium.
private const val COARSE_DEVIATION = 0.05
private const val COARSE_ANGLE = 30.0
private const val MEDIUM_DEVIATION = 0.01
private const val MEDIUM_ANGLE = 15.0
private const val FINE_DEVIATION = 0.0025
private const val FINE_ANGLE = 7.5

/** Whether a mesh export writes one file of every volume, or a file for each volume. */
@Serializable
enum class MeshFiles(val title: String) { ONE("One file"), PER_VOLUME("A file per volume") }

/**
 * How volumes are written as meshes, kept with the app's settings, not in any document: the [detail], and for a custom
 * one its surface [deviation], its normal [angle] and its [longestSide] (none where null), each kept as the user wrote
 * it; the [unit] the file's numbers count in; and whether the volumes go in one file or one [files] each.
 */
@Serializable
data class MeshSettings(
    val detail: MeshDetail = MeshDetail.MEDIUM,
    val deviation: String = "0.01 mm",
    val angle: String = "15 deg",
    val longestSide: String? = null,
    val unit: MeshUnit = MeshUnit.MILLIMETRE,
    val files: MeshFiles = MeshFiles.ONE,
) {
    /** Why these settings cannot mesh anything, or null where they can. */
    val problem: String? get() = if (detail != MeshDetail.CUSTOM) null else custom().exceptionOrNull()?.message

    /** How finely volumes are meshed: the detail's own values, or the custom ones; fails with why they cannot be used. */
    val fineness: MeshFineness get() = if (detail == MeshDetail.CUSTOM) {
        custom().getOrElse { throw StepException(it.message.orEmpty()) }
    } else {
        MeshFineness(detail.deviation, detail.angle * PI / HALF_TURN_DEGREES)
    }

    private fun custom(): Result<MeshFineness> = runCatching {
        val deviation = measured(deviation, Dimension.LENGTH, "surface deviation")
        val angle = measured(angle, Dimension.ANGLE, "normal angle")
        val side = longestSide?.takeIf { it.isNotBlank() }?.let { measured(it, Dimension.LENGTH, "longest side") }
        require(deviation > 0.0) { "The surface deviation must be more than 0 mm" }
        require(angle > 0.0 && angle < PI / 2) { "The normal angle must be more than 0° and less than 90°" }
        require(side == null || side > 0.0) { "The longest side must be more than 0 mm" }
        MeshFineness(deviation, angle, side ?: Double.POSITIVE_INFINITY)
    }

    /** What [definition], the [what] of these settings, comes to in millimetres or radians, as [dimension] wants. */
    private fun measured(definition: String, dimension: Dimension, what: String): Double =
        when (val evaluated = evaluateExpression(definition, emptyMap())) {
            is Checked.Rejected -> throw IllegalArgumentException("The $what cannot be read: ${evaluated.diagnostics.first().message}")
            is Checked.Accepted -> evaluated.value.takeIf { it.dimension == dimension }?.value
                ?: throw IllegalArgumentException("The $what must be $dimension")
        }
}

private const val HALF_TURN_DEGREES = 180.0

/** A mesh file written: its [name] without the extension, and its bytes. */
class MeshFile(val name: String, val bytes: ByteArray)

/**
 * Documents as meshes for printing: every volume of the parts asked for, evaluated, meshed as finely as the settings
 * say and placed where its part stands, written as binary STL (one soup), 3MF (an object per part named for it, its
 * volumes its components, each named and in its colour, with the unit) or OBJ (an object per volume, named).
 */
object MeshDocuments {
    /**
     * [document] titled [title] in [form], each part evaluated by [evaluator], stamped [timestamp], meshed as [settings]
     * say: the volumes of [parts], or of every part where that is null, in one file named [title] or a file each named
     * for its volume.
     */
    fun write(
        document: Document,
        title: String,
        evaluator: Evaluator,
        form: MeshForm,
        timestamp: String,
        settings: MeshSettings = MeshSettings(),
        parts: Set<PartId>? = null,
    ): List<MeshFile> {
        val fineness = settings.fineness
        val chosen = document.parts.filter { parts == null || it.id in parts }
        val several = chosen.size > 1
        // Each volume meshed once, however many parts stand for it: a linked instance's volumes are its source's.
        val meshed = HashMap<Body, SolidMesh>()
        val meshes = chosen.flatMap { part ->
            val placement = Joining.placementOf(document, part.id)
            val evaluation = evaluator.evaluate(document, part.id)
            evaluation.bodies.entries.sortedBy { it.key }.map { (id, body) ->
                val name = StepDocuments.nameOf(part, id).let { if (several) "${part.name} $it" else it }
                // A file holding colours alone gets a material as the one colour that says most of it, as STEP does.
                val colour = evaluation.materials[id]?.body?.exported
                val mesh = meshed.getOrPut(body) { SolidMesh.of(MeshSolid(name, body, group = part.name, colour = colour), fineness) }
                mesh.named(name, part.name, colour).placed(placement)
            }
        }
        if (meshes.isEmpty()) throw StepException("$title has no volume to write")
        val write = { name: String, written: List<SolidMesh> ->
            MeshFile(
                name,
                when (form) {
                    MeshForm.STL -> StlExport.write(name, written, fineness, settings.unit)
                    MeshForm.THREE_MF -> ThreeMfExport.write(name, written, fineness, timestamp, settings.unit)
                    MeshForm.OBJ -> ObjExport.write(name, written, fineness, settings.unit)
                },
            )
        }
        return when (settings.files) {
            MeshFiles.ONE -> listOf(write(title, meshes))
            MeshFiles.PER_VOLUME -> meshes.map { write(it.name, listOf(it)) }
        }
    }
}
