package dittocad.bench

import dittocad.exchange.fileText
import dittocad.kernel.check.area
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.model.document.BlendFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.StepDocuments
import java.io.File

/**
 * Every face and edge of a STEP file's solids as the app opens the file, written so that what a reference kernel did
 * with a face or an edge, named by its own numbering and placed by points, can be matched to dittoCAD's own names. Each
 * part that reads a file of its own is written once: first a line `P<TAB>part<TAB>placement` for it and for each linked
 * copy, the rows of its turn and its shift joined by semicolons; then a line a face, `F<TAB>part<TAB>face<TAB>surface
 * <TAB>area<TAB>point<TAB>placed point<TAB>placed box<TAB>fillet size<TAB>box`; then a line an edge, `E<TAB>part<TAB>face
 * <TAB>other face<TAB>curve<TAB>length<TAB>start<TAB>middle<TAB>end<TAB>placed start<TAB>placed middle<TAB>placed end`.
 * Points are `x,y,z` in millimetres in the part's own frame or placed as the part is; a box is its least and greatest
 * corners; the fillet size is that of the Fillet element holding the face, if one does.
 *
 * Args: the table to write, the STEP file, and optionally points to place ([answer]) and where to write which faces
 * hold them.
 */
fun main(args: Array<String>) {
    val step = File(args[1])
    val opened = StepDocuments.read(fileText(step.readBytes()), step.name)
    val evaluator = opened.solids ?: Evaluator()
    val document = opened.document
    val parts = document.parts.filter { part -> part.features.any { (it.definition as? ImportedFeature)?.fromFile == true } }
    File(args[0]).apply { parentFile?.mkdirs() }.printWriter().use { writer ->
        parts.forEach { part ->
            val base = evaluator.evaluate(document, part.id)
            val placed = Joining.placementOf(document, part.id)
            val sizes = base.heldBlends.mapValues { (_, id) -> sizeOf(part.featureOrNull(id)?.definition) }
            // Each placed instance, the part itself first and then each linked copy: a reference may have placed another.
            val instances = listOf(part.id) + document.linkedTo[part.id].orEmpty()
            instances.forEach { writer.println(listOf("P", part.name, text(Joining.placementOf(document, it))).joinToString("\t")) }
            base.bodies.values.map { it.laidOut() }.forEach { body -> linesOf(part.name, body, placed, sizes).forEach(writer::println) }
            writer.flush()
        }
    }
    if (args.size >
        ANSWERS_ARG
    ) {
        answer(File(args[QUERIES_ARG]), File(args[ANSWERS_ARG]), parts.associateBy { it.name }) { evaluator.evaluate(document, it.id) }
    }
}

/**
 * Which faces hold each point of [queries], `id<TAB>part<TAB>x,y,z` in the part's own frame: those whose surface it lies
 * on and whose boundary it lies within, and those of our edge nearest it where it lies on one, written to [answers] as
 * `id<TAB>face;face<TAB>face;face`. A point a reference gave on a face that several of ours fit by box, area and surface
 * tells them apart; one on a reference's edge finds our edge, however the two kernels split their edges.
 */
private fun answer(queries: File, answers: File, parts: Map<String, Part>, evaluate: (Part) -> Evaluation) {
    val bodies = HashMap<String, List<Body>>()
    answers.printWriter().use { writer ->
        queries.readLines().map { it.split('\t') }.filter { it.size >= QUERY_CELLS }.forEach { (id, name, at) ->
            val p = at.split(',').map(String::toDouble).let { Vec3(it[0], it[1], it[2]) }
            val held = parts[name]?.let { part -> bodies.getOrPut(name) { evaluate(part).bodies.values.map { it.laidOut() } } }.orEmpty()
            val faces = held.flatMap { it.faces }.filter { face ->
                face.surface.point(face.surface.parameters(p)).distanceTo(p) <= ON_SURFACE &&
                    face.locate(p, Tolerance.DEFAULT) != Containment.OUTSIDE
            }
            // Of our edges, a seam has one face on both sides: the nearest of those that run between two.
            val between = held.flatMap { body -> body.edges.map { body.facesOn(it) to it.distanceTo(p) } }
                .filter { (faces, distance) -> faces.size == 2 && distance <= ON_SURFACE }.minByOrNull { it.second }?.first.orEmpty()
            writer.println("$id\t" + faces.joinToString(";") { it.name.value } + "\t" + between.joinToString(";") { it.name.value })
        }
    }
}

/** The lines of [body], a body of the part [part] placed by [placed]: a line a face, then a line an edge. */
private fun linesOf(part: String, body: Body, placed: Transform, sizes: Map<FaceName, String>): List<String> {
    val faces = body.faces.map { face ->
        val inside = face.interiorPoints().firstOrNull() ?: face.bounds.center
        val box = corners(face.bounds.min, face.bounds.max).map(placed::point)
        val least = Vec3(box.minOf { it.x }, box.minOf { it.y }, box.minOf { it.z })
        val most = Vec3(box.maxOf { it.x }, box.maxOf { it.y }, box.maxOf { it.z })
        val area = runCatching { face.area() }.getOrNull() ?: ""
        listOf("F", part, face.name.value, face.surface::class.simpleName, area, text(inside), text(placed.point(inside)))
            .plus(listOf(text(least) + ";" + text(most), sizes[face.name].orEmpty(), text(face.bounds.min) + ";" + text(face.bounds.max)))
    }
    val edges = body.edges.map { edge ->
        val named = body.facesOn(edge).map { it.name.value }
        val ends = ends(edge)
        listOf("E", part, named.getOrElse(0) { "" }, named.getOrElse(1) { "" }, edge.curve::class.simpleName, length(edge))
            .plus(ends.map(::text) + ends.map { text(placed.point(it)) })
    }
    return (faces + edges).map { it.joinToString("\t") }
}

/** The size a blend element holds, in its own words: a fillet's radius. */
private fun sizeOf(definition: Any?): String = (definition as? BlendFeature)?.size.orEmpty()

private fun ends(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)

/** The edge's length, summed over short chords. */
private fun length(edge: Edge): Double = edge.samples(CHORDS).zipWithNext { a, b -> a.distanceTo(b) }.sum()

private fun corners(min: Vec3, max: Vec3): List<Vec3> =
    listOf(min.x, max.x).flatMap { x -> listOf(min.y, max.y).flatMap { y -> listOf(min.z, max.z).map { z -> Vec3(x, y, z) } } }

private fun text(t: Transform): String = listOf(t.row0, t.row1, t.row2, t.translation).joinToString(";", transform = ::text)

private fun text(p: Vec3): String = "%.5f,%.5f,%.5f".format(p.x, p.y, p.z)

private const val CHORDS = 64

private const val QUERIES_ARG = 2

private const val ANSWERS_ARG = 3

private const val QUERY_CELLS = 3

/** How near a reference's point must lie to one of our surfaces to be on it: the two kernels' surfaces differ by less. */
private const val ON_SURFACE = 0.01
