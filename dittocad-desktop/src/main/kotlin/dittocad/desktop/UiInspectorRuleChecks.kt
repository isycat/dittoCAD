package dittocad.desktop

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Selection
import dittocad.ui.change
import dittocad.viewport.EdgeKey

internal const val INSPECTOR_RULES_CHECK = "inspector-rules"

/**
 * `inspector-rules` (docs/ux-standards.md §13): a new document's box. An edge picked reads its ends with the unit
 * once, "x, y, z mm", never a unit after every number (report 675). The box, which adds, has no Separate volumes; a
 * cut through it does, a switch stood beside its Type (report 672).
 */
internal fun UiRun.inspectorRules(): String {
    val (session, box) = boxDocument()
    step("an edge picked") {
        val edge = session.evaluation.solids.getValue(box).edges.first()
        session.view.select(Selection.Edges(listOf(EdgeKey(box.value, edge, emptySet()))))
    }
    if (!settles("the edge's ends read") { texts().any(COORDINATES::matches) }) {
        fail("$name: an edge picked reads no end as x, y, z mm; shown ${texts().filter { it.contains("mm") }}")
    }
    texts().firstOrNull { UNIT_EACH.containsMatchIn(it) }?.let { fail("$name: \"$it\" carries a unit after more than one number") }
    val boxFeature = step("the box") { session.part.features.first { it.name == BOX }.id }
    step("the box picked whole") { session.view.select(Selection.Feature(boxFeature)) }
    if (!settles("the box's inspector") { BOX in texts() }) fail("$name: the box picked shows no inspector naming it")
    if (SEPARATE in texts()) fail("$name: the box, which adds, offers $SEPARATE")
    val hole = step("a cut through the box") {
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "$THROUGH mm",
            origin = listOf("4 mm", "4 mm", "-$BELOW mm"),
            operation = Operation.Cut(),
        )
        val (part, id) = session.part.adding(HOLE, cut)
        session.change(part)
        id
    }
    settled(session, "the cut made").takeIf { it.isNotEmpty() }?.let { fail("$name: the cut made: ${it.joinToString("; ")}") }
    step("the cut picked") { session.view.select(Selection.Feature(hole)) }
    if (!settles("the cut's switch") { SEPARATE in texts() }) fail("$name: a cut picked offers no $SEPARATE switch")
    return "an edge read its ends with the unit once; the box had no $SEPARATE and a cut through it had the switch"
}

private fun UiRun.texts(): Set<String> = step("the window's texts") { textsByLayer.values.flatten().toSet() }

private const val HOLE = "Hole"
private const val SEPARATE = "Separate volumes"

// A value is drawn with a narrow no-break space before its unit (docs/ux-standards.md).
private val COORDINATES = Regex("""-?[\d.]+, -?[\d.]+, -?[\d.]+[ \x{202F}]mm""")
private val UNIT_EACH = Regex("""\d[ \x{202F}]mm, -?\d""")
private const val THROUGH = 200
private const val BELOW = 50
