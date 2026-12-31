package dittocad.ui

/**
 * What each of [changes] is called in the panels, in their order: the property by its name there, a parameter by its own.
 * Two called the same are told apart by what each is of.
 */
internal fun namesOf(changes: List<CadPropertyChange>): List<String> {
    val names = changes.map { change ->
        val steps = STEP.findAll(change.key).map {
            Step(it.groupValues[1].ifEmpty { it.value }, given = it.groupValues[1].isNotEmpty())
        }.toList()
        val last = steps.last()
        val owner = steps.dropLast(1).lastOrNull { it.given || it.name !in UNSAID }
        // A parameter is its value: "Hole", not "Expression".
        if (!last.given && last.name in VALUES && owner?.given == true) owner.said() to null else last.said() to owner?.said()
    }
    val twice = names.groupingBy { it.first }.eachCount().filterValues { it > 1 }.keys
    return names.map { (name, owner) -> if (name in twice && owner != null) "$owner: $name" else name }
}

/** One step of the way to a property: a key of the file, or the name [given] to one of a list. */
private class Step(val name: String, val given: Boolean) {
    fun said(): String = (
        SAID.takeUnless { given }?.get(name)?.invoke()
            ?: if (given) name else name.replace(HUMP) { " ${it.value.lowercase()}" }
        )
        .replaceFirstChar(Char::uppercase)
}

private val STEP = Regex("""\[([^\]]*)]|[^.\[\]]+""")
private val HUMP = Regex("(?<=[a-z0-9])[A-Z]")

/** What holds a property without being anything a panel names. */
private val UNSAID = setOf("definition", "features", "elements", "parts", "parameters")
private val VALUES = setOf("expression", "value")

private val SAID: Map<String, () -> String> = mapOf(
    "angle" to { Language.spoken.angle() },
    "approvedBy" to { Language.spoken.approvedBy() },
    "assembly" to { Language.spoken.assembly() },
    "axis" to { Language.spoken.axis() },
    "base" to { Language.spoken.base() },
    "centre" to { Language.spoken.centre() },
    "constraints" to { Language.spoken.constraints() },
    "construction" to { Language.spoken.construction() },
    "controls" to { Language.spoken.controls() },
    "count" to { Language.spoken.count() },
    "curve" to { Language.spoken.curve() },
    "curves" to { Language.spoken.curves() },
    "date" to { Language.spoken.date() },
    "dimensions" to { Language.spoken.dimensions() },
    "direction" to { Language.spoken.direction() },
    "distance" to { Language.spoken.distance() },
    "drawnBy" to { Language.spoken.drawnBy() },
    "edges" to { Language.spoken.edges() },
    "element" to { Language.spoken.element() },
    "elements" to { Language.spoken.elements() },
    "emissive" to { Language.spoken.emissive() },
    "face" to { Language.spoken.face() },
    "faces" to { Language.spoken.faces() },
    "feature" to { Language.spoken.feature() },
    "file" to { Language.spoken.file() },
    "height" to { Language.spoken.height() },
    "label" to { Language.spoken.label() },
    "landscape" to { Language.spoken.landscape() },
    "length" to { Language.spoken.length() },
    "line" to { Language.spoken.line() },
    "location" to { Language.spoken.location() },
    "material" to { Language.spoken.material() },
    "metallic" to { Language.spoken.metallic() },
    "name" to { Language.spoken.name() },
    "normal" to { Language.spoken.normal() },
    "note" to { Language.spoken.note() },
    "offset" to { Language.spoken.offset() },
    "opacity" to { Language.spoken.opacity() },
    "origin" to { Language.spoken.origin() },
    "parameters" to { Language.spoken.parameters() },
    "part" to { Language.spoken.part() },
    "path" to { Language.spoken.path() },
    "picture" to { Language.spoken.image() },
    "plane" to { Language.spoken.plane() },
    "point" to { Language.spoken.point() },
    "profile" to { Language.spoken.profile() },
    "profiles" to { Language.spoken.profiles() },
    "projection" to { Language.spoken.projection() },
    "radius" to { Language.spoken.radius() },
    "revision" to { Language.spoken.revision() },
    "rotation" to { Language.spoken.rotation() },
    "roughness" to { Language.spoken.roughness() },
    "scale" to { Language.spoken.scale() },
    "shape" to { Language.spoken.shape() },
    "sides" to { Language.spoken.sides() },
    "size" to { Language.spoken.size() },
    "sketch" to { Language.spoken.sketch() },
    "sketches" to { Language.spoken.sketches() },
    "spacing" to { Language.spoken.spacing() },
    "suppressed" to { Language.spoken.suppressed() },
    "text" to { Language.spoken.text() },
    "thickness" to { Language.spoken.thickness() },
    "titleBlock" to { Language.spoken.titleBlock() },
    "view" to { Language.spoken.view() },
    "width" to { Language.spoken.width() },
)
