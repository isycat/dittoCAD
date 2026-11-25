package dittocad.ui

import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.HandleOwner
import dittocad.model.document.snapLinksOf
import kotlin.test.assertTrue

/**
 * Asserts the construction made last is plain construction, a plane, line or point, held by link parts to what was
 * picked (CON-08; Model: links): construction is not special, and has no linked kinds.
 */
internal fun Session.assertMadeTied(what: String = "tied to what was picked") {
    val made = part.features.last()
    val datum = (made.definition as ConstructionFeature).datum
    assertTrue(datum is Datum.Plane || datum is Datum.Line || datum is Datum.Point, "$what: plain construction, $datum")
    assertTrue(document.snapLinksOf(active, HandleOwner.Feature(made.id)).isNotEmpty(), what)
}
