package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.snapLinksOf

/**
 * The size [feature] is made around: its definition's, or for construction a link holds, the offset of its link part
 * it is made around ([leadingLink]).
 */
internal fun Session.leadingSizeOf(feature: FeatureId): SizeField? =
    part.featureOrNull(feature)?.definition?.let(::leadingSize) ?: document.leadingLink(active, feature)?.leadingField

/**
 * The link part [feature] of part [part] is made around, where it is one (Model: links): its facing turned about a line
 * by an angle (a plane at an angle about a line), or its location out along its own Z by a distance (a plane out from a
 * face). That offset is typed and dragged as the value it is made around.
 */
internal fun Document.leadingLink(part: PartId, feature: FeatureId): SnapLink? =
    snapLinksOf(part, HandleOwner.Feature(feature)).firstOrNull {
        it.offset.isNotBlank() && (it.to is Anchor.Turned || it.handle.names == OUT_ALONG_Z)
    }

/** The size the offset of [this] link part is: an angle for a facing turned about a line, else a distance. */
internal val SnapLink.leadingField: SizeField get() = if (to is Anchor.Turned) SizeField.ANGLE else SizeField.DISTANCE

// A location held out along its own Z alone.
private val OUT_ALONG_Z = listOf(HandleNames.LOCATION[2])

/** The offset of the link part [feature] is made around, as a tool's size to set; null where it has none. */
internal fun Session.leadingLinkInput(feature: FeatureId): ToolInput.Size? =
    document.leadingLink(active, feature)?.let { ToolInput.Size(it.leadingField, it.offset) }

/** This document with [link] standing [offset] off its place. */
internal fun Document.withOffset(link: SnapLink, offset: String): Document =
    copy(snapLinks = snapLinks.map { if (it == link) link.copy(offset = offset) else it })
