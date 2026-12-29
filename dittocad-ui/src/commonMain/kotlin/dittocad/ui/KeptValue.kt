package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.isycat.compose.ditto.Maths
import com.isycat.compose.ditto.Measure
import com.isycat.compose.ditto.Worked
import com.isycat.compose.ditto.writtenNumber
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import kotlin.math.PI

/*
 * The shared number field holds a number; a value here is a definition, kept exactly as typed. This is what stands
 * between them: each value shown is worked out from its definition, and each number the field gives back is written as
 * the definition that was typed for it, so nothing typed is ever rounded on its way through a number.
 */

/** A [definition] as a number field shows it: its [number] in its [unit], and where it is more than a number, its [sum]. */
internal class ShownValue(val number: Double?, val sum: String?, val unit: Measure?, val comesTo: String?, val wrong: String?)

/** [definition], which [check] reads, as a number field shows it. */
internal fun shownValueOf(definition: String, check: (String) -> FieldCheck): ShownValue {
    if (definition.isBlank()) return ShownValue(null, null, null, null, null)
    val written = definitionShown(definition)
    return when (val read = check(definition)) {
        is FieldCheck.Invalid -> ShownValue(null, written, null, null, read.reason)
        is FieldCheck.Valid -> {
            val unit = read.value?.dimension?.let(::measureOf)
            val number = plainNumber(definition, unit)
            when {
                number != null -> ShownValue(number, null, unit, null, null)
                else -> ShownValue(read.value?.let(::numberOf), written, unit, read.shown?.let { numberPart(it) }, null)
            }
        }
    }
}

/** The unit numbers of [dimension] are shown in, as the shared fields draw it; null for a plain number. */
internal fun measureOf(dimension: Dimension): Measure? = Units.takenFor(dimension)?.let { unit ->
    if (dimension == Dimension.ANGLE && unit.symbol == DEGREES) Measure.Degrees else Measure.all.first { it.symbol == unit.symbol }
}

/** [quantity] as a number of the unit it is shown in. */
internal fun numberOf(quantity: Quantity): Double = when (quantity.dimension) {
    Dimension.LENGTH -> quantity.value / Units.millimetresPerLength
    Dimension.ANGLE -> if (Units.angle.symbol == DEGREES) quantity.value * HALF_TURN / PI else quantity.value
    else -> quantity.value
}

/** The number [definition] is, where it is no more than one, in [unit]; null for a sum, or a number of another unit. */
private fun plainNumber(definition: String, unit: Measure?): Double? {
    val (number, symbol) = NUMBER_AND_UNIT.matchEntire(definition.trim())?.destructured ?: return null
    return number.toDouble().takeIf { if (unit == null) symbol.isEmpty() else unit.named(symbol) }
}

private fun numberPart(written: String): String = NUMBER_AND_UNIT.matchEntire(written.trim())?.groupValues?.get(1) ?: written

/** [number] of [unit] written as a definition. */
private fun definitionOf(number: Double, unit: Measure?): String {
    val written = writtenNumber(number, VALUE_PLACES)
    return if (unit == null) written else "$written ${if (unit === Measure.Degrees) DEGREES else unit.symbol}"
}

/** What was typed last and what it came to: the number a field gives back stands for this. */
internal class TypedLast {
    var read: Pair<Double, String>? = null
}

/**
 * One value a number field edits: what it shows, and what the field gives back made into definitions for [commit]. What
 * is dragged or typed shows live as one gesture of [session], one step to undo once it is kept and none once it is not.
 */
@Stable
internal class KeptValue(definition: String, check: (String) -> FieldCheck, private val typed: TypedLast) {
    private var definition = definition
    private var check = check
    private var kept: ShownValue? = null
    private var commit: (String) -> Unit = {}
    private var session: Session? = null

    // As it stood before what shows live, which the field goes back to; null while nothing does.
    private var before by mutableStateOf<ShownValue?>(null)
    private var beforeDefinition = definition

    private var sum: String? = null

    /** What the field shows: held as it was while a change shows live, so its sum is still there to be kept or put back. */
    val shown: ShownValue get() = before ?: kept ?: shownValueOf(definition, check).also { kept = it }

    fun goOn(definition: String, check: (String) -> FieldCheck, session: Session?, commit: (String) -> Unit) {
        if (definition != this.definition || check !== this.check) kept = null
        this.definition = definition
        this.check = check
        this.session = session
        this.commit = commit
    }

    val maths = Maths { text, _ ->
        when (val read = this.check(text)) {
            is FieldCheck.Invalid -> Worked.Wrong(read.reason, unfinished = text.isBlank())
            is FieldCheck.Valid -> {
                val value = shownValueOf(read.definition, this.check)
                val number = value.number ?: 0.0
                typed.read = number to read.definition
                Worked.Value(number, plain = value.sum == null)
            }
        }
    }

    fun live(number: Double) {
        val from = before
        // Put back already, as by Escape on the model: the field saying its first value again changes nothing.
        if (from == null && number == shown.number) return
        if (from == null) {
            before = shown
            beforeDefinition = definition
            session?.beginGesture()
        } else if (number == from.number) {
            return putBack()
        }
        commit(written(number))
    }

    fun sum(text: String?) {
        sum = text
    }

    fun set(number: Double) {
        val kept = sum?.let { (check(it) as? FieldCheck.Valid)?.definition } ?: written(number)
        sum = null
        commit(kept)
        typed.read = null
        end()
    }

    /** Puts back what stood before what shows live. */
    fun putBack() {
        if (before == null) return
        commit(beforeDefinition)
        end()
    }

    /** Ends what shows live as it stands. */
    fun end() {
        if (before == null) return
        before = null
        session?.endGesture()
    }

    /** [number] as the field reads: to the document's places, every digit kept while it is [typedIn], a sum's as worked out exactly. */
    fun say(number: Double, typedIn: Boolean): String = shown.let {
        when {
            number == it.number && it.comesTo != null -> it.comesTo
            typedIn -> writtenNumber(number, VALUE_PLACES)
            else -> Units.shown.number(number)
        }
    }

    private fun written(number: Double) = typed.read?.takeIf { it.first == number }?.second ?: definitionOf(number, shown.unit)
}

/** The [KeptValue] of [definition], one for as long as its field is there; fields that share one maths share what was [typed]. */
@Composable
internal fun rememberKeptValue(
    definition: String,
    check: (String) -> FieldCheck,
    typed: TypedLast = remember { TypedLast() },
    onCommit: (String) -> Unit,
): KeptValue {
    val session = LocalValueSession.current
    val kept = remember { KeptValue(definition, check, typed) }
    kept.goOn(definition, check, session, onCommit)
    DisposableEffect(kept) { onDispose(kept::end) }
    return kept
}

private const val DEGREES = "deg"
private const val HALF_TURN = 180.0

// The places after its point a number the field gives is written to: past what a drag's step or a double's noise reaches.
internal const val VALUE_PLACES = 9
private val NUMBER_AND_UNIT = Regex("""([+-]?(?:\d+(?:\.\d*)?|\.\d+))\s*([A-Za-z°]*)""")

/** The session whose document the values within change: Escape takes a value typed live back out of its history. */
val LocalValueSession = staticCompositionLocalOf<Session?> { null }
