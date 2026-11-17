package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import java.io.File
import java.lang.management.ManagementFactory
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.sqrt

/** A round pocket dragged over one face of a solid: where it starts, the way it goes, and how wide it is. */
private class Drag(val mesh: FaceMesh, val from: Vec3, val along: Vec3, val normal: Vec3, val radius: Double) {
    val kind: String get() = mesh.face.surface::class.simpleName.orEmpty()

    /** The pocket's tool at [step] of the drag, half its radius on from the step before. */
    fun tool(step: Int): Body {
        val origin = from + along * (step * radius * STRIDE) - normal * (radius * DEPTH)
        return Solids.cylinder(radius, 2 * radius * DEPTH, "dragged", Frame(origin, along, normal cross along)).orThrow()
    }

    companion object {
        /** A drag over [mesh]'s face from the middle of its largest triangle, along that triangle's longest side; null for a face of no area. */
        fun over(mesh: FaceMesh): Drag? = (0 until mesh.triangles.size / CORNERS).map { t ->
            List(CORNERS) { mesh.positions[mesh.triangles[t * CORNERS + it]] }
        }.maxByOrNull { (a, b, c) -> ((b - a) cross (c - a)).length }?.let { (a, b, c) ->
            val middle = (a + b + c) / CORNERS.toDouble()
            val normal = mesh.face.normalAt(middle)
            val side = listOf(b - a, c - b, a - c).maxBy { it.length }
            val along = side - normal * (side dot normal)
            val radius = (sqrt(((b - a) cross (c - a)).length) / WIDTHS).coerceIn(NARROWEST, WIDEST)
            Drag(mesh, middle, along.normalized(), normal, radius).takeIf { along.length > 0.0 }
        }
    }
}

/** The processor time of this thread [work] takes at its least over [REPEATS] runs, in milliseconds, and what it gave. */
private fun <T> timed(work: () -> T): Pair<T, Double> {
    val clock = ManagementFactory.getThreadMXBean()
    return (1..REPEATS).map {
        val start = clock.currentThreadCpuTime
        work() to (clock.currentThreadCpuTime - start) / MILLION
    }.minBy { it.second }
}

/** The faces of [mesh] made for it and not taken as they stood from [before]: those patched, and those meshed whole. */
private fun madeAnew(mesh: BodyMesh, before: BodyMesh): Pair<List<FaceMesh>, List<FaceMesh>> {
    val stood = IdentityHashMap<Any, Unit>().apply { before.faces.forEach { put(it.positions, Unit) } }
    return mesh.faces.filterNot { it.positions in stood }.partition { it.passing }
}

private fun said(faces: List<FaceMesh>): String = faces.groupBy { it.face.surface::class.simpleName.orEmpty() }.entries
    .joinToString(", ") { (kind, of) -> "${of.size} $kind (${of.sumOf { it.triangles.size / CORNERS }} triangles)" }.ifEmpty { "none" }

/** The rows of one drag over [body], whose mesh at rest is [rest]: each step's cut and its mesh, whole and patched. */
private fun rows(solid: Int, body: Body, rest: BodyMesh, drag: Drag, tessellator: Tessellator): List<String> {
    val label = "| $solid | ${drag.kind} of ${drag.mesh.triangles.size / CORNERS} triangles"
    var whole = rest
    var patched = rest
    return (0..STEPS).map { step ->
        val (cut, cutting) = timed { Booleans.subtract(body, drag.tool(step)) }
        val made =
            (cut as? Outcome.Done)?.value
                ?: return@map "$label | $step | ${"%.1f".format(
                    cutting,
                )} | | | | ${(cut as Outcome.Failed).failure.message.replace('|', '/')} |"
        val (meshed, wholly) = timed { tessellator.mesh(made, whole) }
        val (patchedMesh, patching) = timed { tessellator.mesh(made, patched, passing = true) }
        // A cut that cannot be meshed is said, as a cut that fails is, and the drag goes on from the step before.
        val refused = { how: String, outcome: Outcome<BodyMesh> ->
            "$label | $step | ${"%.1f".format(cutting)} | | | | $how: ${(outcome as Outcome.Failed).failure.message.replace('|', '/')} |"
        }
        val fresh = (meshed as? Outcome.Done)?.value ?: return@map refused("mesh", meshed)
        val passing = (patchedMesh as? Outcome.Done)?.value ?: return@map refused("patch", patchedMesh)
        val (patches, wholes) = madeAnew(passing, patched)
        whole = fresh
        patched = passing
        "$label | $step | ${"%.1f".format(
            cutting,
        )} | ${"%.1f".format(wholly)} | ${"%.1f".format(patching)} | ${said(patches)} | ${said(wholes)} |"
    }
}

/**
 * A round pocket dragged over the faces of the solids of one STEP file that [only] names by their place in the file,
 * from 1, or of them all: over each solid's largest face of every kind of surface, [STEPS] steps of half the pocket's
 * radius. Each step's cut, and the solid's mesh after it made two ways from the mesh of the step before: the faces
 * that changed meshed whole, and patched as a step of a drag is. Processor time of the one thread, the least of
 * [REPEATS] runs; names and numbers only. A drag that takes longer than [limitSeconds] is said to, and left running.
 */
internal fun stepDragReport(path: String, limitSeconds: Long, only: Set<Int>, chord: Double): String {
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val tessellator = Tessellator(chord)
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { only.isEmpty() || it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { solid ->
            val rest = (tessellator.mesh(solid.body) as? Outcome.Done)?.value
            val drags = rest?.faces.orEmpty().groupBy { it.face.surface::class }.values
                .mapNotNull { faces -> Drag.over(faces.maxBy { it.triangles.size }) }
            drags.flatMap { drag ->
                val working = pool.submit<List<String>> { rows(index + 1, solid.body, rest!!, drag, tessellator) }
                try {
                    working.get(limitSeconds, TimeUnit.SECONDS)
                } catch (expected: TimeoutException) {
                    listOf("| ${index + 1} | ${drag.kind} | | | | | | over $limitSeconds s, left running |")
                }
            }.onEach(System.err::println)
        }
    }
    return (
        listOf(
            "| Solid | Face dragged over | Step | Cut ms | Mesh, changed faces whole ms | Mesh, patched ms | Patched | Meshed whole in the patched step |",
            "|---:|---|---:|---:|---:|---:|---|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val CORNERS = 3
private const val STEPS = 4
private const val REPEATS = 3
private const val MILLION = 1e6

/** A step of the drag, in the pocket's radii. */
private const val STRIDE = 0.5

/** How far the pocket's tool reaches either side of the face, in its radii. */
private const val DEPTH = 2.0

/** The side of the face's largest triangle, as its area's root, in the pocket's radii. */
private const val WIDTHS = 6.0
private const val NARROWEST = 0.2
private const val WIDEST = 3.0
