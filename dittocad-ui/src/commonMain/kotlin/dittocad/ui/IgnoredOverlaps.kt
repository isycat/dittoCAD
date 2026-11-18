package dittocad.ui

import dittocad.model.document.PartId

/** How many clashes are not warned of because a part of each has its overlaps ignored. */
internal fun Session.ignoredClashes(): Int =
    if (gesturing || document.parts.size < 2) 0 else clashing?.clashes.orEmpty().count { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }

/** Whether [part]'s overlaps with other parts are ignored: its own setting, or its source's where it is an instance. */
internal fun Session.ignoresOverlaps(part: PartId): Boolean = document.parts.firstOrNull { it.id == part }?.let { shown ->
    shown.link?.source?.let { source -> document.parts.firstOrNull { it.id == source } }?.ignoreOverlaps ?: shown.ignoreOverlaps
} == true

/** Sets whether [part]'s overlaps with other parts are ignored, as one step: "Ignore overlaps of Spring". */
internal fun Session.ignoreOverlaps(part: PartId, ignored: Boolean) =
    changeDocument(document.updatingPart(part) { it.copy(ignoreOverlaps = ignored) })
