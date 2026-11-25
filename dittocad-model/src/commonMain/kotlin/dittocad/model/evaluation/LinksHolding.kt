package dittocad.model.evaluation

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.SnapLink
import dittocad.model.document.constructionRead
import dittocad.model.document.sketchesRead

/**
 * Why this link part cannot hold among [bodies], the bodies of the part it is tied to as last made; null while it can
 * (Model: links). It says so in the link itself: what it is tied to is not there now, by name. It waits, unchanged, and
 * holds again when that comes back.
 */
fun SnapLink.notHolding(
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry> = emptyMap(),
    points: SketchPoints = SketchPoints.NONE,
): Problem? {
    val gone = to.faces.filter { it.faces(bodies).isEmpty() }
    return when {
        to.constructionRead.any { it !in datums } -> Problem(
            "the construction it is tied to is not there now",
            remedy = "bring it back and this holds again, or unlink this part",
        )
        to.sketchesRead.isNotEmpty() && to.point(bodies, datums, points) == null -> Problem(
            "the sketch point it is tied to is not there now",
            remedy = "draw it again and tie this part to it, or unlink this part",
        )
        gone.isNotEmpty() -> Problem(
            "what it is tied to is not there now",
            faces = gone.map { FaceName(it.made) },
            remedy = "bring it back and this holds again, or unlink this part",
        )
        to.point(bodies, datums, points) == null -> Problem(
            "what it is tied to no longer meets where it was tied",
            faces = to.faces.map { FaceName(it.made) },
            remedy = "move them to meet again, or unlink this part",
        )
        else -> null
    }
}
