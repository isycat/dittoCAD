package dittocad.model.document

import dittocad.code.units.Dimension
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.evaluateExpression
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * A file from before things stood by one location and one rotation (owner, 2026-11-18), read as one that does: an
 * element's origin, which carried what it held, is its location, and the angles an instance was turned by its rotation;
 * a volume's placement, carried, turned about a line and grown about a pivot, is its location, its rotation and its
 * scale about its own origin, its mirror plane kept. A turn about X, Y or Z through a point keeps its expressions; one
 * about a line fixed in numbers is written in numbers; one about a line on the model, an edge, a round face's axis or a
 * construction line, is left [Folded.turns] to find where that line lay. A part's origin, which carried every instance
 * of it, is left in [Folded.partOrigins] to fold into its place.
 */
internal object LocationsFolded {
    /** A turn about a line on the model, by the part's place among the parts, the feature, the line and the angle. */
    class Turn(
        val part: Int,
        val feature: FeatureId,
        val about: JsonElement,
        val angle: String,
        val by: List<String>,
        val pivot: List<String>,
    )

    class Folded(val json: JsonObject, val turns: List<Turn>, val partOrigins: Map<Int, List<String>>)

    fun of(tree: JsonObject): Folded {
        val turns = mutableListOf<Turn>()
        val origins = LinkedHashMap<Int, List<String>>()
        val parts = (tree[PARTS] as? JsonArray)?.let { parts ->
            JsonArray(parts.mapIndexed { index, part -> (part as? JsonObject)?.let { folding(it, index, turns, origins) } ?: part })
        }
        val folded = if (parts != null) JsonObject(tree + (PARTS to parts)) else folding(tree, 0, turns, origins)
        val links = (folded[SNAP_LINKS] as? JsonArray)?.let { links -> JsonArray(links.map { (it as? JsonObject)?.let(::relinked) ?: it }) }
        return Folded(links?.let { JsonObject(folded + (SNAP_LINKS to it)) } ?: folded, turns, origins)
    }

    /** A link snapped by an arrow that carried an origin or a placement, as one snapped by the arrow that sets its location. */
    private fun relinked(link: JsonObject): JsonObject {
        val handle = link[HANDLE] as? JsonObject ?: return link
        val names = (handle[NAMES] as? JsonArray)?.map { name ->
            val said = name.jsonPrimitive.content
            OLD_ARROWS.firstNotNullOfOrNull { old -> old.indexOf(said).takeIf { it >= 0 } }?.let { JsonPrimitive(LOCATION_ARROWS[it]) }
                ?: name
        } ?: return link
        return JsonObject(link + (HANDLE to JsonObject(handle + (NAMES to JsonArray(names)))))
    }

    private fun folding(part: JsonObject, index: Int, turns: MutableList<Turn>, origins: MutableMap<Int, List<String>>): JsonObject {
        lengths(part[ORIGIN]).takeIf { origin -> part[ORIGIN] != null && origin.any { !isNothing(it) } }?.let { origins[index] = it }
        val elements = (part[ELEMENTS] as? JsonArray)?.map { (it as? JsonObject)?.let(::element) ?: it }
        val features = (part[FEATURES] as? JsonArray)?.map { feature ->
            (feature as? JsonObject)?.let { feature(it, index, turns) } ?: feature
        }
        return JsonObject(
            part - ORIGIN + listOfNotNull(elements?.let { ELEMENTS to JsonArray(it) }, features?.let { FEATURES to JsonArray(it) }),
        )
    }

    /** An element's origin, which carried what it held, as its location; an instance's angles as its rotation. */
    private fun element(element: JsonObject): JsonObject {
        val link = element[LINK] as? JsonObject
        val angles = link?.get(ANGLES)
        return JsonObject(
            element - ORIGIN - LINK + listOfNotNull(
                element[ORIGIN]?.let { LOCATION to it },
                angles?.let { ROTATION to it },
                link?.let { LINK to JsonObject(it - ANGLES) },
            ),
        )
    }

    private fun feature(feature: JsonObject, part: Int, turns: MutableList<Turn>): JsonObject {
        val placement = feature[PLACEMENT] as? JsonObject ?: return feature
        val by = lengths(placement[BY])
        val pivot = lengths(placement[PIVOT])
        val angle = placement[ANGLE]?.jsonPrimitive?.content ?: NO_TURN
        val scale = placement[SCALE]?.jsonPrimitive?.content ?: UNSCALED
        val about = placement[ABOUT] as? JsonObject
        val kind = about?.get(KIND)?.jsonPrimitive?.content ?: PRINCIPAL
        val turned = !isNothing(angle)
        val stand = when {
            !turned -> Stand(sum(pivot, by), UNTURNED, pivot)
            kind == PRINCIPAL -> {
                val axis = about?.get(AXIS)?.jsonPrimitive?.content?.let(Axis::valueOf) ?: if (about == null) Axis.Z else Axis.X
                val through = about?.let { lengths(it[ORIGIN]) } ?: AT_ORIGIN
                principal(through, axis, Placed(angle, by, pivot, scale))
            }
            kind == FIXED -> fixed(about, angle, by, pivot)
            else -> null
        } ?: Stand(sum(pivot, by), UNTURNED, pivot).also {
            turns += Turn(part, FeatureId(feature[ID]?.jsonPrimitive?.content.orEmpty()), checkNotNull(about), angle, by, pivot)
        }
        return JsonObject(
            feature - PLACEMENT + listOfNotNull(
                (LOCATION to texts(stand.location)).takeIf { stand.location != AT_ORIGIN },
                (ROTATION to texts(stand.rotation)).takeIf { stand.rotation != UNTURNED },
                (ORIGIN to texts(stand.origin)).takeIf { stand.origin != AT_ORIGIN },
                (SCALE to JsonPrimitive(scale)).takeIf { scale != UNSCALED },
                placement[MIRROR]?.let { MIRRORED_IN to it },
            ),
        )
    }

    /**
     * A turn by [angle] about [axis] through [through], after a growth about [pivot], then a carry [by]: its origin at
     * the line's point, kept in its expressions, where the growth is about the same point or there is none; otherwise
     * at the pivot, its location found in numbers.
     */
    private fun principal(through: List<String>, axis: Axis, placed: Placed): Stand? {
        if (placed.scale.trim() == UNSCALED || through == placed.pivot) {
            return Stand(sum(through, placed.by), turnAbout(axis, placed.angle), through)
        }
        val (angle, by, pivot) = placed
        val rotation = turnAbout(axis, angle)
        val (point, carry, at) = listOf(through, by, pivot).map { numbers(it) ?: return null }
        val turn = Transform.rotation(AXES[axis.ordinal], radians(angle) ?: return null, point)
        return Stand(Locating.lengthsWritten(carry + turn.point(at)), rotation, pivot)
    }

    /** A turn about a line fixed where it lay, in numbers: its rotation and location in numbers, its origin at the pivot. */
    private fun fixed(about: JsonObject?, angle: String, by: List<String>, pivot: List<String>): Stand? {
        val origin = (about?.get(ORIGIN) as? JsonArray)?.map { it.jsonPrimitive.content.toDouble() } ?: return null
        val direction = (about[DIRECTION] as? JsonArray)?.map { it.jsonPrimitive.content.toDouble() } ?: return null
        val (carry, at) = listOf(by, pivot).map { numbers(it) ?: return null }
        val turn = Transform.rotation(
            Vec3(direction[0], direction[1], direction[2]),
            radians(angle) ?: return null,
            Vec3(origin[0], origin[1], origin[2]),
        )
        return Stand(Locating.lengthsWritten(carry + turn.point(at)), Locating.anglesWritten(Locating.rotationOf(turn)), pivot)
    }

    /** A rotation by [angle] about [axis] alone. */
    private fun turnAbout(axis: Axis, angle: String) = UNTURNED.mapIndexed { index, none -> if (index == axis.ordinal) angle else none }

    /** What an old placement wrote: an [angle] to turn by, a carry [by], a [pivot] and a [scale] about it. */
    private data class Placed(val angle: String, val by: List<String>, val pivot: List<String>, val scale: String)

    private class Stand(val location: List<String>, val rotation: List<String>, val origin: List<String>)

    /** Three lengths written without parameters, in millimetres; null where one reads a parameter. */
    private fun numbers(written: List<String>): Vec3? = written.map { expression ->
        evaluateExpression(expression, emptyMap()).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value ?: return null
    }.let { Vec3(it[0], it[1], it[2]) }

    private fun radians(angle: String): Double? =
        evaluateExpression(angle, emptyMap()).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value

    private fun lengths(element: JsonElement?): List<String> = (element as? JsonArray)?.map { it.jsonPrimitive.content } ?: AT_ORIGIN

    private fun texts(lengths: List<String>) = JsonArray(lengths.map(::JsonPrimitive))

    private fun sum(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
        when {
            isNothing(b) -> a
            isNothing(a) -> b
            else -> "$a + ($b)"
        }
    }

    private val AXES = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    private val OLD_ARROWS = listOf(listOf("Origin x", "Origin y", "Origin z"), listOf("Move by x", "Move by y", "Move by z"))

    /** The names of a location's arrows, as the move handle names them. */
    val LOCATION_ARROWS = listOf("Location x", "Location y", "Location z")
    private const val SNAP_LINKS = "snapLinks"
    private const val HANDLE = "handle"
    private const val NAMES = "names"
    private const val PARTS = "parts"
    private const val ELEMENTS = "elements"
    private const val FEATURES = "features"
    private const val LINK = "link"
    private const val ANGLES = "angles"
    private const val PLACEMENT = "placement"
    private const val LOCATION = "location"
    private const val ROTATION = "rotation"
    private const val ORIGIN = "origin"
    private const val SCALE = "scale"
    private const val MIRROR = "mirror"
    private const val MIRRORED_IN = "mirroredIn"
    private const val BY = "by"
    private const val PIVOT = "pivot"
    private const val ANGLE = "angle"
    private const val ABOUT = "about"
    private const val KIND = "kind"
    private const val AXIS = "axis"
    private const val DIRECTION = "direction"
    private const val PRINCIPAL = "principal"
    private const val FIXED = "fixed"
    private const val ID = "id"
}
