package dittocad.ui

import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition

internal enum class SketchKind(val one: () -> String, val many: () -> String) {
    POINT({ Language.spoken.point() }, { Language.spoken.sketchPoints() }),
    LINE({ Language.spoken.line() }, { Language.spoken.sketchLines() }),
    ARC({ Language.spoken.arc() }, { Language.spoken.sketchArcs() }),
    CIRCLE({ Language.spoken.circle() }, { Language.spoken.sketchCircles() }),
    SPLINE({ Language.spoken.spline() }, { Language.spoken.sketchSplines() }),
    EQUATION({ Language.spoken.equationCurve() }, { Language.spoken.sketchEquationCurves() }),
    CONSTRAINT({ Language.spoken.constraint() }, { Language.spoken.constraints() }),
    REGION({ Language.spoken.region() }, { Language.spoken.sketchRegions() }),
    TEXT({ Language.spoken.text() }, { Language.spoken.sketchTexts() }),
    ;

    fun counted(count: Int): String {
        val name = if (count == 1) one() else many()
        return "$count ${if (Language.current == Language.German) name else name.lowercase()}"
    }
}

internal fun SketchCurve.kind(): SketchKind = when (this) {
    is SketchCurve.Line -> SketchKind.LINE
    is SketchCurve.Arc -> SketchKind.ARC
    is SketchCurve.Circle -> SketchKind.CIRCLE
    is SketchCurve.Spline -> SketchKind.SPLINE
    is EquationCurve -> SketchKind.EQUATION
}

internal fun SketchDefinition.counted(picked: List<SketchItem>): String {
    val counts = picked.mapNotNull { item ->
        when (item) {
            is SketchItem.Curve -> curvesById[item.id]?.kind()
            is SketchItem.Point -> SketchKind.POINT
            is SketchItem.Constraint -> SketchKind.CONSTRAINT
            is SketchItem.Region -> SketchKind.REGION
            is SketchItem.Text -> SketchKind.TEXT
        }
    }.groupingBy { it }.eachCount()
    return SketchKind.entries.mapNotNull { kind -> counts[kind]?.let(kind::counted) }.joinToString()
}
