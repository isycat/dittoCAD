package dittocad.model.document

import dittocad.code.renamedInMaths
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A curve a formula draws: [form] gives its points for each value of its variable from [from] to [to], in a frame of its
 * own whose origin is [anchor] and whose x axis is turned [rotation] from the sketch's. Its [start] and [end] are where
 * the formula puts the ends of that range, held there by the curve itself, so constraints on them or on [anchor] move the
 * whole curve as one. Every formula and size is maths, stored as written, and reads parameters by name.
 */
@Serializable
@SerialName("equation")
data class EquationCurve(
    override val id: SketchCurveId,
    val anchor: SketchPointId,
    val start: SketchPointId,
    val end: SketchPointId,
    val form: EquationForm,
    val from: String,
    val to: String,
    val rotation: String = "0 deg",
    override val construction: Boolean = false,
) : SketchCurve {
    override val points: List<SketchPointId> get() = listOf(anchor, start, end)
    override val ends: List<SketchPointId> get() = listOf(start, end)

    /** Every expression of the curve: its formulas, its range and its rotation. */
    val expressions: List<String> get() = form.formulas + listOf(from, to, rotation)

    override val namesRead: Set<String> get() = expressions.flatMap(::namesIn).toSet() - form.variable

    override fun asConstruction(construction: Boolean) = copy(construction = construction)

    override fun through(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) =
        copy(id = id, anchor = point(anchor), start = point(start), end = point(end))

    // A parameter named as the variable is not read, so renaming it changes nothing; naming one so would hide it.
    override fun renamed(from: String, to: String): SketchCurve? = when {
        from !in namesRead -> this
        to == form.variable -> null
        else -> copy(
            form = form.renamed { renamedInMaths(it, from, to) },
            from = renamedInMaths(this.from, from, to),
            to = renamedInMaths(this.to, from, to),
            rotation = renamedInMaths(rotation, from, to),
        )
    }
}

/** How an [EquationCurve]'s formula gives its points: from x, from a parameter t, or round its anchor from an angle. */
@Serializable
sealed interface EquationForm {
    /** The name the formulas give the value they are evaluated at. */
    val variable: String

    val formulas: List<String>

    fun renamed(rename: (String) -> String): EquationForm

    /** y = f(x): x a length along the curve's x axis, y a length. */
    @Serializable
    @SerialName("y-of-x")
    data class OfX(val y: String) : EquationForm {
        override val variable: String get() = X
        override val formulas: List<String> get() = listOf(y)

        override fun renamed(rename: (String) -> String) = copy(y = rename(y))
    }

    /** x = f(t), y = g(t): t a plain number, x and y lengths. */
    @Serializable
    @SerialName("parametric")
    data class Parametric(val x: String, val y: String) : EquationForm {
        override val variable: String get() = T
        override val formulas: List<String> get() = listOf(x, y)

        override fun renamed(rename: (String) -> String) = copy(x = rename(x), y = rename(y))
    }

    /** r = f(t): t an angle from the curve's x axis, r a length from its anchor. */
    @Serializable
    @SerialName("polar")
    data class Polar(val r: String) : EquationForm {
        override val variable: String get() = T
        override val formulas: List<String> get() = listOf(r)

        override fun renamed(rename: (String) -> String) = copy(r = rename(r))
    }

    private companion object {
        const val X = "x"
        const val T = "t"
    }
}
