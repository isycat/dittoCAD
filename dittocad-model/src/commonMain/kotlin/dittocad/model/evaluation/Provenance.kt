package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.code.Checked
import dittocad.model.code.Interpreter
import dittocad.model.code.checked
import dittocad.model.code.parseExpression
import dittocad.model.document.FeatureId
import dittocad.model.units.Quantity

/** The feature whose geometry [face] came from: every face the model makes is named after its feature's id first. */
fun makerOf(face: FaceName): FeatureId = FeatureId(face.value.takeWhile { it != BODY_SEPARATOR && it != ROLE_SEPARATOR })

/** What [expression] evaluates to with [parameters], or why it cannot be evaluated, as a feature's expressions are. */
fun evaluateExpression(expression: String, parameters: Map<String, Quantity>): Checked<Quantity> =
    checked { Interpreter("", parameters).evaluate(parseExpression(expression)) }

// A program's faces are named `<feature>/<body>.<role>`, an extrusion's `<feature>.<role>`.
private const val BODY_SEPARATOR = '/'
private const val ROLE_SEPARATOR = '.'
