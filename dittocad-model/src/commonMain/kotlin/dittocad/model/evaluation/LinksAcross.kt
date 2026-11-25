package dittocad.model.evaluation

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.Document
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink

/*
 * Links between parts (CON-08; Model: links, one link mechanism): a feature or an element of one part held to a place on
 * another is solved by the model as a link within its part is, the place read where the other part's evaluation put it
 * and brought into the holding part's own coordinates as the two parts stand. The link stays as it is written; only the
 * evaluation reads it so.
 */

/**
 * Each link of [document] holding something of part [part] to a place on another part that [evaluated] gives, with the
 * same link reading that place where it stands now, fixed in [part]'s own coordinates: what the evaluation of [part]
 * solves in its stead. A part's place is the one written for it. A link to a part not evaluated yet, as one whose links
 * read [part] in turn, and one whose place is not there, are left out: the window follows them.
 */
fun Document.linksAcross(part: PartId, evaluated: (PartId) -> Evaluation?): Map<SnapLink, SnapLink> {
    if (!linksAcrossParts) return emptyMap()
    val holder = Joining.placementOf(this, part).inverse()
    return snapLinks.filter { it.handle.part == part && it.across }
        .mapNotNull { link ->
            val there = evaluated(link.to.part) ?: return@mapNotNull null
            val into = holder after Joining.placementOf(this, link.to.part)
            link.to.fixedIn(part, there, into)?.let { link to link.copy(to = it) }
        }.toMap()
}

/** Whether any link holds something of one part to a place on another, other than a part's own place. */
val Document.linksAcrossParts: Boolean get() = snapLinks.any(SnapLink::across)

private val SnapLink.across: Boolean get() = to.part != handle.part && handle.of != HandleOwner.Part

/** The parts whose places the links holding something of part [part] read: those evaluated before it, where they can be. */
fun Document.partsLinkedFrom(part: PartId): Set<PartId> =
    snapLinks.filter { it.handle.part == part && it.across }.mapTo(HashSet()) { it.to.part }

/**
 * [this] place, read in [there], its part's evaluation, as a place of part [part] fixed where [into] brings it: a point at
 * its point, and a way, a line's or a plane's normal, through two points along it. A facing turned about a line keeps
 * both its places, so its angle is still the link's offset.
 */
private fun Anchor.fixedIn(part: PartId, there: Evaluation, into: Transform): Anchor? {
    if (this is Anchor.Turned) {
        return Anchor.Turned(part, from.fixedIn(part, there, into) ?: return null, about.fixedIn(part, there, into) ?: return null)
    }
    val carrier = carrier(there.bodies, there.datums) ?: return null
    val at = into.point(carrier.at)
    val way = carrier.way?.let { into.direction(it) } ?: return fixedAt(part, at)
    return Anchor.Between(part, listOf(fixedAt(part, at), fixedAt(part, at + way)), share = 0.0)
}

/** A place of part [part] fixed at [at], in its own coordinates. */
private fun fixedAt(part: PartId, at: Vec3) = Anchor.OnPlane(part, SketchPlane.XY, listOf(at.x, at.y, at.z))
