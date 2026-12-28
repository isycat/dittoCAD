package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.measureOf
import dittocad.model.document.snapLinksOf

/** The link naming the place [feature] of part [part], construction, measures its angle, distance or share from. */
internal fun Document.leadingLink(part: PartId, feature: FeatureId): SnapLink? {
    val datum = (partsById[part]?.featureOrNull(feature)?.definition as? ConstructionFeature)?.datum ?: return null
    return snapLinksOf(part, HandleOwner.Feature(feature)).firstOrNull { !it.measureOf(datum).isNullOrBlank() }
}

internal val SnapLink.leadingField: SizeField
    get() = when {
        to is Anchor.Turned -> SizeField.ANGLE
        along -> SizeField.PORTION
        else -> SizeField.DISTANCE
    }

/** The number construction is made around, open to type as it is made: its angle, its distance or its share of the way. */
internal fun Datum.leading(): Pair<SizeField, String>? = when (this) {
    is Datum.Plane -> listOf(SizeField.ANGLE to angle, SizeField.DISTANCE to distance)
    is Datum.Line -> listOf(SizeField.ANGLE to angle)
    is Datum.Point -> listOf(SizeField.PORTION to share)
}.firstOrNull { (_, value) -> value.isNotBlank() }

/** This construction with the number it is made around, where that is [field], written [value]. */
internal fun Datum.withLeading(field: SizeField, value: String): Datum = when {
    leading()?.first != field -> this
    this is Datum.Plane -> if (field == SizeField.ANGLE) copy(angle = value) else copy(distance = value)
    this is Datum.Line -> copy(angle = value)
    this is Datum.Point -> copy(share = value)
    else -> this
}

/** This document with [link] standing [offset] off its place. */
internal fun Document.withOffset(link: SnapLink, offset: String): Document =
    copy(snapLinks = snapLinks.map { if (it == link) link.copy(offset = offset) else it })
