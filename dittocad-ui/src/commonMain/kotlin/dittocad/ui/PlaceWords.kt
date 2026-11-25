package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.BodyId

/** Place [place], in the part's own words. */
fun Session.describe(place: Anchor): String {
    fun bodyOf(body: BodyId) = part.featureOrNull(body.creator)?.let { bodyName(this, body.value) } ?: "a volume not there now"
    return when (val to = place) {
        // Named by the sides they lie between, as a person says them: "the edge between the top and front faces of block".
        is Anchor.Corner -> sidesOf(to.faces).takeIf {
            it.size > 1
        }?.let { "the vertex at the ${spoken(it)} of ${bodyOf(to.faces.first().body)}" }
            ?: "a vertex of ${bodyOf(to.faces.first().body)}"
        is Anchor.OnEdge -> sidesOf(to.faces).takeIf { it.size == 2 }
            ?.let { "the edge between the ${spoken(it)} faces of ${bodyOf(to.faces.first().body)}" }
            ?: "an edge of ${bodyOf(to.faces.first().body)}"
        is Anchor.Centre -> sidesOf(to.faces).takeIf { it.size == 2 }
            ?.let { "the centre of the round between the ${spoken(it)} faces of ${bodyOf(to.faces.first().body)}" }
            ?: "the centre of a round edge of ${bodyOf(to.faces.first().body)}"
        is Anchor.OnFace -> describe(to.face)
        is Anchor.OnPlane -> "the ${to.plane.name} plane"
        is Anchor.Construction -> part.featureOrNull(to.feature)?.name
            ?: "construction not there now"
        is Anchor.Between -> "the point between ${to.ends.joinToString(" and ") { describe(it) }}"
        is Anchor.Centroid -> "the centroid of ${to.of.joinToString(" and ") { describe(it) }}"
        is Anchor.Meeting -> "where ${to.places.joinToString(" and ") { describe(it) }} meet"
        is Anchor.Sketched -> part.featureOrNull(to.sketch)?.name?.let { "point ${to.point.value} of $it" }
            ?: "a sketch not there now"
        is Anchor.Square -> "the way square to ${to.places.joinToString(" and ") { describe(it) }}"
        is Anchor.Turned -> "${describe(to.from)}, turned about ${describe(to.about)}"
    }
}
