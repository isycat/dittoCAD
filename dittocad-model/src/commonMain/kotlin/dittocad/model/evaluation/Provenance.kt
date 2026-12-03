package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.Diagnostic
import dittocad.code.Evaluated
import dittocad.code.Span
import dittocad.code.evaluate
import dittocad.code.parseMaths
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId

/**
 * The feature whose geometry [face] came from: every face the model makes is named after its feature's id first, a
 * blend's as `<feature>[<faces it lies between>]`.
 */
fun makerOf(face: FaceName): FeatureId = face.value.let { name ->
    makerEnd(name).let { end -> FeatureId(if (end == name.length) name else name.substring(0, end)) }
}

/** Where the maker's id ends in a face's [name]: its length where nothing follows the id. */
private fun makerEnd(name: String): Int {
    for (at in name.indices) {
        val char = name[at]
        if (char == BODY_SEPARATOR || char == ROLE_SEPARATOR || char == CUTTERS_OPEN) return at
    }
    return name.length
}

/**
 * The makers of many faces read one after another, as of every face of a mesh, each as [makerOf] reads it: a maker read
 * before is given again rather than copied out of the name anew, and as a feature's faces come together, the one read
 * last is tried first. Each new mesh of an edit's every step had each face's maker copied out of its name.
 */
class MakersRead {
    private val read = ArrayList<FeatureId>()

    /** The makers read so far, each once, in the order first read. */
    val makers: List<FeatureId> get() = read

    /** [face]'s maker, by its place in [makers]. */
    fun placeOf(face: FaceName): Int {
        val name = face.value
        val end = makerEnd(name)
        for (at in read.indices.reversed()) {
            val known = read[at].value
            if (known.length == end && name.regionMatches(0, known, 0, end)) return at
        }
        read += FeatureId(if (end == name.length) name else name.substring(0, end))
        return read.size - 1
    }

    /** [face]'s maker. */
    fun of(face: FaceName): FeatureId = read[placeOf(face)]
}

/**
 * The faces a blend's face lies between, as its name gives them (`<feature>[<face>|<face>]`, a corner's three): an edge
 * treatment's face, of a fillet, a chamfer or any other, names the faces whose edge or corner it took. Each may be a
 * blend's face itself, brackets and all. Null for a face not named so.
 */
fun blendSidesOf(face: FaceName): List<FaceName>? {
    val name = face.value
    val open = makerEnd(name)
    if (open >= name.length || name[open] != CUTTERS_OPEN) return null
    val sides = ArrayList<FaceName>(2)
    var depth = 0
    var from = open + 1
    for (at in from until name.length) {
        when (name[at]) {
            CUTTERS_OPEN -> depth++
            CUTTERS_CLOSE -> if (depth == 0) {
                sides += FaceName(name.substring(from, at))
                return sides.takeIf { it.size > 1 }
            } else {
                depth--
            }
            SIDES_SEPARATOR -> if (depth == 0) {
                sides += FaceName(name.substring(from, at))
                from = at + 1
            }
        }
    }
    return null
}

/** Every feature [reference] names: the one that made the face, and each whose face split it on the way. */
fun featuresIn(reference: FaceReference): Set<FeatureId> = reference.value
    .split(SPLIT, PIECE, CUTTERS_OPEN, CUTTERS_CLOSE, CUTTERS_SEPARATOR)
    .filter { it.isNotEmpty() && it.first().isLetter() }
    .map { makerOf(FaceName(it)) }
    .toSet()

/**
 * The name [face] was given by the feature that made it, before the features after it split or trimmed it: up to its
 * first split or piece mark outside brackets, as a blend's face between two split faces names them whole.
 */
fun baseOf(face: FaceName): FaceReference {
    val end = firstOutside(face.value) { it == SPLIT || it == PIECE }
    return FaceReference(if (end < 0) face.value else face.value.substring(0, end))
}

/** Whether [face] is one of the pieces a face was split into: it carries a piece mark outside brackets. */
fun isPiece(face: FaceName): Boolean = firstOutside(face.value) { it == PIECE } >= 0

/** Where the first character of [name] outside brackets that is [wanted] stands, or -1, in one pass: names are read often. */
private inline fun firstOutside(name: String, wanted: (Char) -> Boolean): Int {
    var depth = 0
    for (index in name.indices) {
        when (val char = name[index]) {
            CUTTERS_OPEN -> depth++
            CUTTERS_CLOSE -> depth--
            else -> if (depth == 0 && wanted(char)) return index
        }
    }
    return -1
}

/**
 * The plane of the planar face [reference] names among [bodies], as a sketch drawn on it sees it: the face's own axes,
 * its normal pointing out of the body. Null where no such face is there, or the face is not flat.
 */
fun planeOf(reference: FaceReference, bodies: Collection<Body>): Frame? {
    // The piece of a split face it names, else the face, whole or any piece of it, else the face it became one with.
    val whole = baseOf(FaceName(reference.value))
    val face = bodies.firstNotNullOfOrNull { it.faceOfName(FaceName(reference.value)) }
        ?: bodies.flatMap { it.faces }.firstOrNull { baseOf(it.name) == whole }
        ?: bodies.firstNotNullOfOrNull { it.faceNamed(FaceName(reference.value)) }
        ?: return null
    val frame = (face.surface as? Plane)?.frame ?: return null
    return if (face.forward) frame else Frame(frame.origin, frame.x, -frame.y)
}

/**
 * [planeOf] the face [reference] names among [bodies], reading only the bodies that hold it, or a piece of it: of the
 * rest it is noted that they hold none of it, so one of them changed leaves what stands on the face as it is.
 */
fun planeAmong(reference: FaceReference, bodies: Map<BodyId, Body>): Frame? {
    val (name, whole) = FaceName(reference.value).let { it to baseOf(it) }
    // Found by its name on each solid where it stands; its plane alone carried into the part.
    // A face that became one with another, as two flat faces a move brings into one plane, answers to its name there.
    val holding = bodies.havingStanding("face ${reference.value}") { _, body ->
        body.faces.any { baseOf(it.name) == whole } || body.faceNamed(name) != null
    }.values
    val (volume, face) = holding.firstNotNullOfOrNull { volume -> volume.solid.faceOfName(name)?.let { volume to it } }
        ?: holding.firstNotNullOfOrNull { volume -> volume.solid.faces.firstOrNull { baseOf(it.name) == whole }?.let { volume to it } }
        ?: holding.firstNotNullOfOrNull { volume -> volume.solid.faceNamed(name)?.let { volume to it } }
        ?: return null
    return planeOf(face)?.let(volume::plane)
}

/** What the maths [expression] evaluates to with [parameters], or why it cannot be evaluated, as a feature's expressions are. */
fun evaluateExpression(expression: String, parameters: Map<String, Quantity>): Checked<Quantity> =
    when (val parsed = parseMaths(expression)) {
        is Checked.Rejected -> parsed
        is Checked.Accepted -> when (val value = parsed.value.evaluate(parameters::get)) {
            is Evaluated.Value -> Checked.Accepted(value.quantity)
            is Evaluated.Failed -> Checked.Rejected(listOf(Diagnostic(value.reason, Span(0, expression.length))))
        }
    }

// A program's faces are named `<feature>/<body>.<role>`, an extrusion's `<feature>.<role>`, a blend's
// `<feature>[<face>|<face>]`; a Boolean adds `~` and the face it was cut by to a face it splits, and `#` and a number to
// each piece.
private const val SPLIT = '~'
private const val PIECE = '#'
private const val CUTTERS_OPEN = '['
private const val CUTTERS_CLOSE = ']'
private const val CUTTERS_SEPARATOR = ','
private const val SIDES_SEPARATOR = '|'

private const val BODY_SEPARATOR = '/'
private const val ROLE_SEPARATOR = '.'
