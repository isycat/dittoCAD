package dittocad.ui

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.transformed
import dittocad.model.document.PartId
import dittocad.model.evaluation.Clash
import dittocad.model.evaluation.Interference
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody

/**
 * Where the document's parts, placed, take up the same space; none while a drag is under way, which would find them
 * anew each step, nor where the document has one part.
 */
internal fun Session.clashes(): List<Clash> =
    if (gesturing || document.parts.size < 2) emptyList() else LastClashes.of(this, joined().placements)

/** Where parts clash, as the view draws it from the part being edited: see-through, in the colour of a cut. */
internal fun Session.clashBodies(): List<SceneBody> {
    val seen = (joined().placements[active] ?: Transform.IDENTITY).inverse()
    return clashes().flatMapIndexed { index, clash ->
        clash.overlap.mapIndexedNotNull { piece, body ->
            val drawn = if (seen == Transform.IDENTITY) body else body.transformed(seen)
            (Tessellator(Session.CHORD_TOLERANCE).mesh(drawn) as? Outcome.Done)?.value?.let { mesh ->
                SceneBody("$CLASH$index.$piece", drawn, mesh, CLASH_COLOUR)
            }
        }
    }
}

/** Whether the body [body] of the scene is where parts clash, drawn and never picked. */
internal fun clashing(body: String): Boolean = body.startsWith(CLASH)

/** The clashes of [part] in words, each with the other part and how much space they share. */
internal fun Session.clashesOf(part: PartId?): List<String> = clashes().filter { part == null || it.a == part || it.b == part }.map {
    "${document.part(it.a).name} and ${document.part(it.b).name} overlap by ${Units.written.length(it.volume)}\u00b3"
}

/**
 * The clashes last found, kept as the view redraws: one entry, for the placings and parts as made when last asked,
 * replaced by the next. Read and written on the interface thread alone.
 */
private object LastClashes {
    private var last: Pair<List<Any>, List<Clash>>? = null

    fun of(session: Session, placements: Map<PartId, Transform>): List<Clash> {
        val made = session.document.parts.map { session.resultOf(it.id).evaluation }
        val key = listOf(placements, made)
        last?.takeIf { it.first == key }?.let { return it.second }
        val found = Interference.of(session.document, { session.resultOf(it).evaluation.bodies.values }, placements)
        last = key to found
        return found
    }
}

internal const val CLASH = "clash:"
private val CLASH_COLOUR = Rgb(220, 80, 80)
