package dittocad.bench

import dittocad.exchange.fileText
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan

/** A surface's kind and sizes, and how many degrees its own direction, a plane's normal or a round face's axis, leans from [way]. */
private fun described(surface: Surface, way: Vec3): String {
    val leans = { own: Vec3 -> "%.4f°".format(acos(abs(own dot way).coerceAtMost(1.0)) * DEGREES) }
    return when (surface) {
        is Plane -> "Plane ${leans(surface.frame.z)}"
        is Cylinder -> "Cylinder r%.3f ${leans(surface.frame.z)}".format(surface.radius)
        is Cone -> "Cone %.2f° ${leans(surface.frame.z)}".format(atan(abs(surface.slope)) * DEGREES)
        is Torus -> "Torus %.3f/%.3f ${leans(surface.frame.z)}".format(surface.major, surface.minor)
        is Sphere -> "Sphere r%.3f".format(surface.radius)
        else -> surface::class.simpleName.orEmpty()
    }
}

/** The faces that share an edge with [face], each with whether the two run smoothly into each other along it. */
private fun beside(body: Body, face: Face): List<Pair<Face, Boolean>> = face.edges.flatMap { edge ->
    body.faces.filter { it !== face && edge in it.edges }.map {
        it to
            (it.normalAt(edge.midpoint).distanceTo(face.normalAt(edge.midpoint)) <= SMOOTH)
    }
}.distinct()

private fun counted(kinds: List<String>): String = kinds.groupingBy {
    it
}.eachCount().entries.joinToString("; ") { "${it.value} ${it.key}" }

/** What a pull of [face] by [by] says where it does not go, with the faces it names, each described; none where it goes. */
private fun said(body: Body, face: Face, by: Double, way: Vec3): String? =
    (Shells.moveFace(body, face.name, by) as? Outcome.Failed)?.failure?.let { failure ->
        val named = failure.faces.mapNotNull { name -> body.faces.firstOrNull { it.name == name } }
        val where = failure.trace?.lineSequence()?.filter {
            "dittocad." in it
        }?.take(FRAMES)?.joinToString(" < ", " in ") { it.trim() }.orEmpty()
        "${failure.message}$where [${named.joinToString("; ") { described(it.surface, way) }}]"
    }

/**
 * Every flat face of the solids of one STEP file that [only] names by their place in the file, from 1, that does not go
 * [asked] millimetres out or in, half a millimetre where none is asked: its name, how many loops bound it, what each pull
 * said, and the faces round it, those it runs smoothly into and the ones those run smoothly on into, each by kind, size
 * and lean from the pull. A pull the kernel stopped on a fault of its own in is listed with the calls the fault was in.
 * Names, numbers and messages only. A pull that takes longer than [limitSeconds] is said to, and left running.
 */
internal fun stepRefusedReport(path: String, limitSeconds: Long, only: Set<Int>, asked: Double?): String {
    val pull = asked ?: PULL
    val uses = StepSplit.of(fileText(File(path).readBytes()), File(path).nameWithoutExtension)
    val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    val rows = uses.groupBy { it.step }.entries.withIndex().filter { it.index + 1 in only }.flatMap { (index, entry) ->
        StepImport.read(entry.key).flatMap { solid ->
            val body = solid.body
            body.faces.filter { it.surface is Plane }.mapNotNull { face ->
                val way = face.normalAt(face.edges.first().midpoint)
                val pulls = listOf(pull, -pull).map { by -> bounded(pool, limitSeconds) { said(body, face, by, way) } }
                val smooth = beside(body, face).filter { it.second }.map { it.first }
                val onward = smooth.flatMap { round ->
                    beside(body, round).filter { it.second && it.first !== face && it.first !in smooth }
                }
                    .map { it.first }.distinct()
                val around = "smooth into ${counted(
                    smooth.map {
                        described(it.surface, way)
                    },
                )} | on into ${counted(onward.map { described(it.surface, way) })}"
                "| ${index + 1} | ${face.name.value.replace(
                    '|',
                    '/',
                )} | ${face.loops.size} | ${pulls[0] ?: "goes"} | ${pulls[1] ?: "goes"} | $around |"
                    .takeIf { pulls.any { it != null } }
            }.onEach(System.err::println)
        }
    }
    return (
        listOf(
            "| Solid | Face | Loops | Out $pull mm | In $pull mm | Runs smoothly into | Those run on into |",
            "|---:|---|---:|---|---|---|---|",
        ) + rows
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

// How far a face is pulled where no distance is asked for, in millimetres.
private const val PULL = 0.5

// How many of the kernel's own calls a fault is listed with, the nearest first.
private const val FRAMES = 6
private const val SMOOTH = 1e-6
private const val DEGREES = 57.29577951308232
