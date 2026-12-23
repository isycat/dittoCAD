package dittocad.model.exchange

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.exchange.mesh.MeshFineness
import dittocad.exchange.mesh.MeshShelf
import dittocad.exchange.mesh.MeshSolid
import dittocad.exchange.mesh.MeshUnit
import dittocad.exchange.mesh.ObjExport
import dittocad.exchange.mesh.SolidMesh
import dittocad.exchange.mesh.StlExport
import dittocad.exchange.mesh.ThreeMfExport
import dittocad.exchange.step.StepException
import dittocad.kernel.Tasks
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.letGoOfReads
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.RawPlacing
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
 * Volumes meshed for printing as [fineness] says, each kept by the volume it is a mesh of: a volume no edit has made
 * again is never meshed again, as a document printed twice, or edited in one part and printed again, meshes only what
 * changed. Never changed once made: [MeshDocuments.meshed] makes the next.
 */
class PrintMeshes(
    val fineness: MeshFineness? = null,
    val byBody: Map<Body, SolidMesh> = emptyMap(),
    /** How many volumes were meshed in making these, the rest taken from those kept before: work, counted. */
    val madeNow: Int = 0,
) {
    /** Whether any of its meshes holds its numbers itself, none kept on a shelf ([MeshShelf]). */
    val held: Boolean get() = byBody.values.any { !it.onShelf }

    /** The same meshes, each kept on [shelf] where it can be ([SolidMesh.shelvedOn]). */
    fun shelvedOn(shelf: MeshShelf): PrintMeshes = PrintMeshes(fineness, byBody.mapValues { (_, mesh) -> mesh.shelvedOn(shelf) }, madeNow)
}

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
    ): List<MeshFile> = write(document, title, { evaluator.evaluate(document, it) }, form, timestamp, settings, parts).first

    /**
     * As the other [write], each part's evaluation [evaluationOf] gives it, as the window has it already, and each
     * volume's mesh taken from [kept] where it is there, the rest meshed side by side through [tasks]: the files, and
     * the meshes of every volume written, to keep for the next.
     */
    // A volume's raw motion places its one mesh whole; a placement in a mirror turns its triangles round (SolidMesh.placed).
    @OptIn(RawPlacing::class)
    @Suppress("LongParameterList")
    fun write(
        document: Document,
        title: String,
        evaluationOf: (PartId) -> Evaluation,
        form: MeshForm,
        timestamp: String,
        settings: MeshSettings = MeshSettings(),
        parts: Set<PartId>? = null,
        kept: PrintMeshes = PrintMeshes(),
        tasks: Tasks = Tasks.ONE_BY_ONE,
    ): Pair<List<MeshFile>, PrintMeshes> {
        val fineness = settings.fineness
        val chosen = document.parts.filter { parts == null || it.id in parts }
        val several = chosen.size > 1
        val volumes = chosen.flatMap { part ->
            val placement = Joining.placementOf(document, part.id)
            val evaluation = evaluationOf(part.id)
            evaluation.bodies.entries.sortedBy { it.key }.map { (id, body) ->
                val name = StepDocuments.nameOf(part, id).let { if (several) "${part.name} $it" else it }
                // A file holding colours alone gets a material as the one colour that says most of it, as STEP does.
                // The solid meshed where it stands and placed by its motion too: one mesh however many parts place it.
                val solid = MeshSolid(name, body.solid, group = part.name, colour = evaluation.materials[id]?.body?.exported)
                Volume(solid, body.own?.let { placement after it } ?: placement)
            }
        }
        if (volumes.isEmpty()) throw StepException("$title has no volume to write")
        // Each volume meshed once, however many parts stand for it: a linked instance's volumes are its source's.
        val meshed = meshed(volumes.map { it.solid }, fineness, kept, tasks)
        val meshes = volumes.map { (solid, placement) ->
            meshed.byBody.getValue(solid.body).named(solid.name, solid.group, solid.colour).placed(placement)
        }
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
        val files = when (settings.files) {
            MeshFiles.ONE -> listOf(write(title, meshes))
            MeshFiles.PER_VOLUME -> meshes.map { write(it.name, listOf(it)) }
        }
        return files to meshed
    }

    /**
     * The meshes of [solids] as fine as [fineness]: those [kept] has at that fineness taken from it, the rest meshed side
     * by side through [tasks]; only these solids' are kept, so what an edit made again is let go. What meshing a solid
     * read of its shapes is let go as soon as it is meshed where [resting] says nothing else reads it, not held till
     * every solid is meshed: at most one solid's reads a task are held at once, however many solids there are.
     */
    fun meshed(
        solids: List<MeshSolid>,
        fineness: MeshFineness,
        kept: PrintMeshes,
        tasks: Tasks = Tasks.ONE_BY_ONE,
        resting: (Body) -> Boolean = { false },
    ): PrintMeshes {
        val have = kept.byBody.takeIf { kept.fineness == fineness }.orEmpty()
        val wanted = solids.distinctBy { it.body }
        val missing = wanted.filter { it.body !in have }
        val made = missing.zip(tasks.all(missing.map { solid -> { meshedOnce(solid, fineness, resting) } }))
        val byBody = LinkedHashMap<Body, SolidMesh>(wanted.size * 2)
        wanted.forEach { solid -> have[solid.body]?.let { byBody[solid.body] = it } }
        made.forEach { (solid, mesh) -> byBody[solid.body] = mesh }
        return PrintMeshes(fineness, byBody, made.size)
    }

    /** [solid] meshed as fine as [fineness], and what that read of it let go where [resting] says nothing else reads it. */
    private fun meshedOnce(solid: MeshSolid, fineness: MeshFineness, resting: (Body) -> Boolean): SolidMesh =
        SolidMesh.of(solid, fineness).also { if (resting(solid.body)) solid.body.letGoOfReads() }

    private data class Volume(val solid: MeshSolid, val placement: Transform)
}
