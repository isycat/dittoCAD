package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.BodyId

/** Place [place], in the part's own words. */
fun Session.describe(place: Anchor): String {
    val target = resultOf(place.part)
    fun bodyOf(body: BodyId) = target.linkedBodyName(body) ?: Language.spoken.aVolumeNotThereNow()
    return when (val to = place) {
        // Named by the sides they lie between, as a person says them: "the edge between the top and front faces of block".
        is Anchor.Corner -> target.sidesOf(to.faces).takeIf {
            it.size > 1
        }?.let { Language.spoken.theVertexAtTheOf(spoken(it), bodyOf(to.faces.first().body)) }
            ?: Language.spoken.aVertexOf(bodyOf(to.faces.first().body))
        is Anchor.OnEdge -> target.sidesOf(to.faces).takeIf { it.size == 2 }
            ?.let { Language.spoken.theEdgeBetweenTheFacesOf(spoken(it), bodyOf(to.faces.first().body)) }
            ?: Language.spoken.anEdgeOf(bodyOf(to.faces.first().body))
        is Anchor.Centre -> target.sidesOf(to.faces).takeIf { it.size == 2 }
            ?.let { Language.spoken.theCentreOfTheRoundBetween(spoken(it), bodyOf(to.faces.first().body)) }
            ?: Language.spoken.theCentreOfARoundEdge(bodyOf(to.faces.first().body))
        is Anchor.OnFace -> target.describe(to.face)
        is Anchor.OnPlane -> Language.spoken.thePlane2(to.plane.name)
        is Anchor.Construction -> target.part.featureOrNull(to.feature)?.name
            ?: Language.spoken.constructionNotThereNow()
        is Anchor.Between -> "the point between ${to.ends.joinToString(" and ") { describe(it) }}"
        is Anchor.Centroid -> "the centroid of ${to.of.joinToString(" and ") { target.describe(it) }}"
        is Anchor.Meeting -> "where ${to.places.joinToString(" and ") { describe(it) }} meet"
        is Anchor.Sketched -> target.part.featureOrNull(to.sketch)?.name?.let { Language.spoken.pointOf(to.point.value, it) }
            ?: Language.spoken.aSketchNotThereNow()
        is Anchor.Square -> "the way square to ${to.places.joinToString(" and ") { describe(it) }}"
        is Anchor.Halfway -> Language.spoken.halfwayBetween(describe(to.places.first()), describe(to.places.last()))
        is Anchor.Turned -> Language.spoken.turnedAbout(describe(to.from), describe(to.about))
    }
}
