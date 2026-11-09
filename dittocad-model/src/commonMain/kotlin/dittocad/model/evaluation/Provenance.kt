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
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId

/**
 * The feature whose geometry [face] came from: every face the model makes is named after its feature's id first, a
 * blend's as `<feature>[<faces it lies between>]`.
 */
fun makerOf(face: FaceName): FeatureId =
    FeatureId(face.value.takeWhile { it != BODY_SEPARATOR && it != ROLE_SEPARATOR && it != CUTTERS_OPEN })

/** Every feature [reference] names: the one that made the face, and each whose face split it on the way. */
fun featuresIn(reference: FaceReference): Set<FeatureId> = reference.value
    .split(SPLIT, PIECE, CUTTERS_OPEN, CUTTERS_CLOSE, CUTTERS_SEPARATOR)
    .filter { it.isNotEmpty() && it.first().isLetter() }
    .map { makerOf(FaceName(it)) }
    .toSet()

/** The name [face] was given by the feature that made it, before the features after it split or trimmed it. */
fun baseOf(face: FaceName): FaceReference = FaceReference(face.value.substringBefore(SPLIT).substringBefore(PIECE))

/**
 * The plane of the planar face [reference] names among [bodies], as a sketch drawn on it sees it: the face's own axes,
 * its normal pointing out of the body. Null where no such face is there, or the face is not flat.
 */
fun planeOf(reference: FaceReference, bodies: Collection<Body>): Frame? {
    val face = bodies.flatMap { it.faces }.firstOrNull { baseOf(it.name) == reference } ?: return null
    val frame = (face.surface as? Plane)?.frame ?: return null
    return if (face.forward) frame else Frame(frame.origin, frame.x, -frame.y)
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

private const val BODY_SEPARATOR = '/'
private const val ROLE_SEPARATOR = '.'
