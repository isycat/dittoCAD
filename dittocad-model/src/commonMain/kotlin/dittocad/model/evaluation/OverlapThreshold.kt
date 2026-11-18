package dittocad.model.evaluation

import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.units.Dimension
import dittocad.model.document.Document
import dittocad.numbers.Real

/**
 * The document's overlap warning threshold, in millimetres, exactly as written ("0.05 mm" is five hundredths, never the
 * double nearest it): overlaps no thicker than it are not warned of. Nothing where it is not a length, so every
 * overlap is warned of rather than none.
 */
fun overlapThresholdOf(document: Document): Real =
    parseMaths(document.overlapThreshold).valueOrNull()?.exactly { null }?.takeIf { it.dimension == Dimension.LENGTH }?.value
        ?: Real.ZERO

/** Whether [text] is a length an overlap warning threshold can be: one written exactly, nothing or more. */
fun isOverlapThreshold(text: String): Boolean =
    parseMaths(text).valueOrNull()?.exactly { null }?.let { it.dimension == Dimension.LENGTH && (it.value.signum() ?: 0) >= 0 } == true
