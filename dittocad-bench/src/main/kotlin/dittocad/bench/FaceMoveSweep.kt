package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.shiftFaceAloneWhile
import dittocad.kernel.construct.shiftFaceSweptWhile
import dittocad.kernel.construct.shiftFaceWhile
import dittocad.kernel.construct.stepFaceWhile
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import java.io.File
import kotlin.math.acos

/**
 * Every face of a STEP file's solids that is not a fillet or a chamfer, moved out and in along its normal, each move
 * written as one line of a table, with what explains a refusal: the resolution the solid is worked at, the accuracy the
 * file states for it, and for the corner or edge a refusal names, how many faces meet there and how nearly the least
 * crossing pair of them is tangent. Run by tools/face-sweep.sh, which shares the moves among one JVM a core.
 *
 * Args: the table to write, the STEP file, the share `i/n` (the moves whose place in order is i modulo n), the
 * distances in millimetres separated by commas, the milliseconds a move may take before it is stopped and written as
 * over, `file` to work each solid at the accuracy its file states or `model` to work it as the kernel does now, and
 * `shift` to carry each face whole along its normal as a drag of its location does ([Shells.shiftFace]), `alone` to
 * carry it so by the direct move alone, no other way tried ([Shells.shiftFaceAloneWhile]), or `offset` to move it along
 * its normal everywhere ([Shells.moveFace]), and optionally a part of a solid's name to sweep only those
 * solids, and the end of a face's name to sweep only that face.
 */
fun main(args: Array<String>) {
    val sweep = SweepArgs(args)
    val atFileAccuracy = args.getOrNull(SWEEP_ACCURACY_ARG) == "file"
    val how = args.getOrNull(SWEEP_HOW_ARG)
    val named = args.getOrNull(SWEEP_SOLID_ARG).orEmpty()
    val only = args.getOrNull(SWEEP_FACE_ARG).orEmpty()
    val file = File(sweep.path)
    // Each solid once, under the name of the part the file gives it, which tells apart solids of one name in several parts.
    val solids = StepSplit.of(fileText(file.readBytes()), file.nameWithoutExtension).distinctBy { it.step }
        .flatMap { use -> StepImport.read(use.step).map { use.name to it } }
        .filter { (part, _) -> named in part }
    val moves = solids.asSequence().flatMap { (part, solid) ->
        val worked = (if (atFileAccuracy) Tolerance(linear = solid.accuracy) else Tolerance.DEFAULT).over(solid.body)
        val blends = blendFaces(solid.body)
        val sweeping = Sweeping(worked, blends, sweep.limit, how)
        solid.body.faces.filter { (how == "step" || it.name !in blends) && it.name.value.endsWith(only) }.asSequence()
            .flatMap { face -> sweep.distances.map { distance -> { swept(part, solid, face, distance, sweeping).line } } }
    }
    sweep.write(SweepLine.HEADER, moves)
}

/** The faces of [body] read as fillets or chamfers: moved by their own handles, so not swept here. */
private fun blendFaces(body: Body) = (
    Rounds.withSwept(body).map { it.face } +
        body.faces.filter { ChamferMoves.chamferOf(body, it.name) != null }.map { it.name }
    ).toSet()

/** How a sweep moves its faces: at what resolution, how long a move may take, and [how]: carried whole, alone, or offset. */
private class Sweeping(val worked: Tolerance, val blends: Set<*>, val limit: Long, val how: String?)

private fun swept(part: String, solid: ImportedSolid, face: Face, distance: Double, sweeping: Sweeping): SweepLine = with(sweeping) {
    val body = solid.body
    val start = System.nanoTime()
    val deadline = start + limit * NANOS_A_MILLI
    val going = { System.nanoTime() < deadline }
    // A kernel that throws instead of failing is written as a fault, with what it threw, and the sweep goes on.
    val moved = runCatching {
        when (how) {
            "step" -> Shells.stepFaceWhile(body, face.name, distance, worked, going)
            "offset" -> Shells.moveFaceWhile(body, face.name, distance, worked, going)
            "alone" -> Shells.shiftFaceAloneWhile(body, face.name, normalOf(face) * distance, worked, going)
            "swept" -> Shells.shiftFaceSweptWhile(body, face.name, normalOf(face) * distance, worked, going)
            else -> Shells.shiftFaceWhile(body, face.name, normalOf(face) * distance, worked, going)
        }
    }
    val ms = (System.nanoTime() - start) / NANOS_A_MILLI
    val beside = body.facesBeside(face).any { it.name in blends }
    val base = SweepLine(part, face, distance, ms, worked.linear, solid.accuracy, beside)
    moved.fold({ judged(base, body, worked, it) }, { base.copy(result = "FAULT", why = it.toString()) })
}

/** [base] with what [made], a move of a face of [body], came to: made, refused, or stopped as over its time. */
private fun judged(base: SweepLine, body: Body, worked: Tolerance, made: Outcome<Body>?): SweepLine = when (made) {
    null -> base.copy(result = "OVER")
    is Outcome.Done -> BodyCheck.findingsSince(made.value, listOf(body), worked).firstOrNull()
        ?.let { base.copy(result = "NO", why = "the moved body's checks find: $it") } ?: base.copy(result = "OK")
    is Outcome.Failed -> base.copy(result = "NO", why = made.failure.message).at(body, made.failure)
}

/** [face]'s outward normal where a drag of it reads it: at the middle of its first edge, or inside a face of no edges. */
internal fun normalOf(face: Face): Vec3 = face.normalAt(face.edges.firstOrNull()?.midpoint ?: face.bounds.center)

/**
 * What every sweep is given: the table to write, the STEP file, its share `i/n` of the moves (those whose place in
 * order is i modulo n), the distances in millimetres separated by commas, and the milliseconds a move may take.
 */
internal class SweepArgs(args: Array<String>) {
    val out = args[0]
    val path = args[1]
    private val share = args[2].split('/').map(String::toInt)
    val distances = args[3].split(',').map(String::toDouble)
    val limit = args[SWEEP_LIMIT_ARG].toLong()

    /** Writes [header], then the line of each move of [moves] in this sweep's share, each as soon as it is made. */
    fun write(header: String, moves: Sequence<() -> String>) {
        File(out).apply { parentFile?.mkdirs() }.printWriter().use { writer ->
            writer.println(header)
            moves.filterIndexed { place, _ -> place % share[1] == share[0] }.forEach { move ->
                writer.println(move())
                writer.flush()
            }
        }
    }
}

/** One move's line of the table. */
private data class SweepLine(
    val solid: String,
    val face: Face,
    val distance: Double,
    val ms: Long,
    val worked: Double,
    val accuracy: Double,
    val besideBlend: Boolean,
    val result: String = "",
    val why: String = "",
    val cornerFaces: Int? = null,
    val leastAngle: Double? = null,
    val offBy: Double? = null,
) {
    /** The corner nearest where [failure] says it stopped: how many faces meet there, and how nearly two are tangent. */
    fun at(body: Body, failure: Failure): SweepLine {
        val where = failure.at.firstOrNull() ?: return this
        val corner = body.vertices.minByOrNull { it.position.distanceTo(where) } ?: return this
        val faces = body.facesAt(corner)
        return copy(cornerFaces = faces.size, leastAngle = body.leastAngle(faces, corner), offBy = corner.position.distanceTo(where))
    }

    val line: String
        get() = listOf(
            solid, face.name.value, face.surface::class.simpleName, distance, result, ms, worked, accuracy, besideBlend,
            cornerFaces ?: "", leastAngle?.let { "%.3g".format(it) } ?: "", offBy?.let { "%.3g".format(it) } ?: "",
            why.replace('\t', ' ').replace('\n', ' '),
        ).joinToString("\t")

    companion object {
        const val HEADER =
            "solid\tface\tsurface\tdistance\tresult\tms\tworked\taccuracy\tbesideBlend\tcornerFaces\tleastAngle\tcornerOffBy\twhy"
    }
}

/** The faces meeting at [corner], each once. */
private fun Body.facesAt(corner: Vertex): List<Face> = edgesEnding(corner).flatMap(::facesOn).distinct()

/** The least angle, in radians, between the normals of two of [faces] that share an edge at [corner]. */
private fun Body.leastAngle(faces: List<Face>, corner: Vertex): Double? = edgesEnding(corner).mapNotNull { edge ->
    facesOn(edge).takeIf { it.size == 2 && it.all { face -> face in faces } }?.let { (a, b) ->
        acos(a.normalAt(corner.position).dot(b.normalAt(corner.position)).coerceIn(-1.0, 1.0))
    }
}.minOrNull()

private const val SWEEP_LIMIT_ARG = 4

private const val SWEEP_ACCURACY_ARG = 5

private const val SWEEP_HOW_ARG = 6

private const val SWEEP_SOLID_ARG = 7

private const val SWEEP_FACE_ARG = 8

internal const val NANOS_A_MILLI = 1_000_000L
