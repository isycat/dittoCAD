package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.model.document.Feature

/**
 * Where construction [this] stands (Model: attributes): carried from where its own numbers place it by its own location,
 * rotation, growth and reflection, as any feature's volumes are, from where its scope stands, [place]. A plane is its own
 * XY, a line its own way, a point its own origin, each moved so.
 */
internal fun Feature.constructionPlace(place: Transform, parameters: Map<String, Quantity>): Transform =
    motionIn(place, parameters, emptyMap(), emptyMap())?.let { it.carry after place } ?: throw FeatureFailure(
        Problem(
            "the plane it is reflected in is not there, or its scale is not a number above nothing",
            remedy = "reflect it in a principal or fixed plane, or give it a scale above nothing",
        ),
    )

/**
 * [this], where construction [written] stands as written, carried to where [solved], the same with the links holding it
 * met as the run reached it, stands, its scope standing at [place]; null where they leave it as written.
 */
internal fun DatumGeometry.carried(written: Feature, solved: Feature, place: Transform, parameters: Map<String, Quantity>): DatumGeometry? =
    if (written == solved) {
        null
    } else {
        movedBy(solved.constructionPlace(place, parameters) after written.constructionPlace(place, parameters).inverse())
    }
