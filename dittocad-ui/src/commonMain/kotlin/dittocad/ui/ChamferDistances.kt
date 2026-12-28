package dittocad.ui

import dittocad.code.Expression
import dittocad.code.Operator
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.BlendFeature
import dittocad.model.document.FaceReference
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.tan

internal fun BlendFeature.otherDistance(half: FaceReference?): String = if (half == null) second else forks.first { it.at == half }.second

internal fun SizeField.targetAt(half: FaceReference?): Target = half?.let { Target.Half(it, this) } ?: Target.Size(this)

internal class ChamferDistances(blend: BlendFeature, private val half: FaceReference?, private val scope: Map<String, Quantity>) {
    val first = blend.sizeAt(half)
    val second = blend.secondAt(half)
    private val follows = blend.otherDistance(half).isBlank()
    private val distance = length(first)
    private val other = length(second)
    val angle = if (distance != null && other != null) Units.shown.angle(atan2(other, distance)) else null

    private fun length(written: String) = quantityOf(written, scope, Dimension.LENGTH)?.value?.takeIf { it > 0 && it.isFinite() }

    fun checkAngle(text: String): FieldCheck {
        val checked = expressionCheck(scope, Dimension.ANGLE)(text)
        if (checked !is FieldCheck.Valid) return checked
        val radians = quantityOf(checked.definition, scope, Dimension.ANGLE)?.value
        return if (radians != null && radians > 0 && radians < PI / 2) checked else FieldCheck.Invalid(Language.spoken.chamferAngleRange())
    }

    fun firstChanges(written: String, mode: SizeField): List<Change> {
        val change = Change(SizeField.DISTANCE.targetAt(half), keeping(first, distance, written))
        val ratio = if (mode == SizeField.ANGLE && !follows && other != null) distance?.let { length(written)?.div(it) } else null
        return listOfNotNull(change, ratio?.let { Change(SizeField.SECOND_DISTANCE.targetAt(half), scaledDistance(second, it)) })
    }

    fun edit(field: SizeField, written: String): Change {
        val target = SizeField.SECOND_DISTANCE.targetAt(half)
        if (field == SizeField.SECOND_DISTANCE) return Change(target, if (follows) written else keeping(second, other, written))
        require(field == SizeField.ANGLE)
        val radians = checkNotNull(quantityOf(written, scope, Dimension.ANGLE)).value
        val ratio = tan(radians)
        val expression = if (follows || second == first || parseMaths(second).valueOrNull() is Expression.Literal) {
            scaledDistance(first, ratio)
        } else {
            val size = checkNotNull(distance)
            val base = if (second.names().containsAll(first.names())) {
                second
            } else {
                "($second) * (($first) / ${Units.typed(Quantity.length(size))})"
            }
            scaledDistance(base, size * ratio / checkNotNull(other))
        }
        return Change(target, expression)
    }

    private fun keeping(before: String, value: Double?, written: String): String {
        val wanted = length(written)
        val scales = parseMaths(written).valueOrNull() is Expression.Literal && parseMaths(before).valueOrNull() !is Expression.Literal
        return if (scales && value != null && wanted != null) {
            scaledDistance(before, wanted / value)
        } else {
            written
        }
    }
}

private fun String.names(): Set<String> = parseMaths(this).valueOrNull()?.readNames().orEmpty()

// Fold an earlier scale into this one so repeated edits never build a chain of multiplications.
internal fun scaledDistance(written: String, scale: Double): String {
    val parsed = parseMaths(written).valueOrNull()
    if (parsed is Expression.Literal && parsed.unit != null) {
        val value = Quantity.of(parsed.number.toDouble(), checkNotNull(parsed.unit))
        return checkNotNull(Units.typed(Quantity.length(value.value * scale)))
    }
    val product = (parsed as? Expression.Binary)?.takeIf { it.operator == Operator.TIMES }
    val factor = (product?.right as? Expression.Literal)?.takeIf { it.unit == null }
    val base = if (factor == null) written else checkNotNull(product).left.toMaths()
    val multiplier = checkNotNull(Units.typed(Quantity.number(scale * (factor?.number?.toDouble() ?: 1.0))))
    return if (multiplier == "1") base else "($base) * $multiplier"
}
