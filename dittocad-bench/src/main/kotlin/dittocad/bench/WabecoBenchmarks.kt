package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import java.io.File

/** Where the Wabeco assembly is on the owner's machine: read in place, never copied. `-Pwabeco=<file>` names another place. */
private const val WABECO = "F:/Projects/pc/wabeco/Support Wabeco.STEP"

/** How far a face of the largest solid is moved, in millimetres. */
private const val PULL = 0.5

/** The cylinder cut through the largest solid has this share of its box's smallest side for its radius. */
private const val HOLE_SHARE = 0.1

/**
 * The Wabeco assembly's work, as the owner asked for it in the benchmark, the operations and not its loading alone
 * (report 563): its solids read one by one, meshed, a flat face of its largest solid moved and a cylinder cut through
 * the middle of that solid. Where the file is not on this machine, nothing is timed and the report says why.
 */
internal fun wabecoTimings(path: String = System.getProperty("dittocad.wabeco") ?: WABECO): Pair<List<Timing>, String?> {
    val file = File(path)
    if (!file.isFile) return emptyList<Timing>() to "Wabeco is not timed: $path is not on this machine."
    val steps = StepSplit.of(fileText(file.readBytes()), file.nameWithoutExtension).map { it.step }.distinct()
    val bodies = steps.flatMap { step -> StepImport.read(step).map { it.body } }
    val largest = bodies.maxBy { it.faces.size }
    val pulled = largest.faces.filter { it.surface is Plane }.firstOrNull { face ->
        Shells.moveFace(largest, face.name, PULL) is Outcome.Done
    }
    val drill = drillThrough(largest)
    val drilled = Booleans.subtract(largest, drill) is Outcome.Done
    val faces = "${largest.faces.size} faces"
    val timings = listOfNotNull(
        time("Wabeco: read its ${steps.size} solids one by one", warmups = 1, runs = RUNS) {
            steps.forEach { StepImport.read(it) }
        },
        time("Wabeco: mesh its ${bodies.size} bodies, $CHORD_MM mm chord", warmups = 1, runs = RUNS) {
            bodies.forEach { Tessellator(CHORD_MM).mesh(it) }
        },
        pulled?.let { face ->
            time("Wabeco: move ${face.name.value} of the largest solid ($faces) $PULL mm", warmups = 1, runs = RUNS) {
                Shells.moveFace(largest, face.name, PULL).orThrow()
            }
        },
        if (drilled) {
            time("Wabeco: cut a cylinder through the middle of the largest solid ($faces)", warmups = 1, runs = RUNS) {
                Booleans.subtract(largest, drill).orThrow()
            }
        } else {
            null
        },
    )
    val missing = listOfNotNull(
        "no flat face of the largest solid moves $PULL mm".takeIf { pulled == null },
        "the cylinder cut through the largest solid is refused".takeIf { !drilled },
    )
    return timings to missing.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "Wabeco: ", postfix = ".")
}

/** A cylinder through the middle of [body]'s box, along its shortest side, a [HOLE_SHARE] of its smallest side across. */
private fun drillThrough(body: Body): Body {
    val box = body.bounds
    val size = box.size
    val sides = listOf(
        size.x to Frame(box.center - Vec3(size.x, 0.0, 0.0), Vec3.Y, Vec3.Z),
        size.y to Frame(box.center - Vec3(0.0, size.y, 0.0), Vec3.Z, Vec3.X),
        size.z to Frame(box.center - Vec3(0.0, 0.0, size.z), Vec3.X, Vec3.Y),
    )
    val (length, frame) = sides.minBy { it.first }
    return Solids.cylinder(length * HOLE_SHARE, 2 * length, "drill", frame).orThrow()
}

private const val RUNS = 5
private const val CHORD_MM = 0.02
