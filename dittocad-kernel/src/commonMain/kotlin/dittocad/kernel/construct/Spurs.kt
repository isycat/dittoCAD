package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops

/**
 * This body with the spurs of its faces' outlines taken out: an edge a loop runs out along and straight back, with the
 * same face on both its sides, bounds nothing. Two fillets that met over a wall no thickness of which is left, as a
 * bore's and a plate's rim's where the bore's side reaches the plate's, leave one where they come off.
 */
internal fun Body.withoutSpurs(): Body {
    val cut = faces.map { face ->
        val loops = face.loops.map { it.withoutSpurs() }
        if (loops == face.loops) face else face.withLoops(loops)
    }
    return if (cut == faces) this else Body(cut, motion)
}

private fun Loop.withoutSpurs(): Loop {
    val kept = ArrayList<Coedge>()
    for (use in coedges) if (kept.lastOrNull() == use.reversed()) kept.removeLast() else kept += use
    // The loop closes on itself: a spur may be run out along at its end and back at its start.
    val round = (0..kept.size / 2).first { at -> at == kept.size / 2 || kept[at] != kept[kept.lastIndex - at].reversed() }
    val open = kept.subList(round, kept.size - round)
    return if (open.isEmpty() || open.size == coedges.size) this else Loop(open.toList())
}
