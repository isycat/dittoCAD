package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.Located
import dittocad.model.document.Part
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.round

/**
 * Where a [Located] thing stands, as a move: its own origin taken to its location, turned by its rotation, A about X,
 * then B about Y, then C about Z, through it. Each number is read as an expression; one that is not a length or an
 * angle is a problem said through [refuse], and read as nothing.
 */
object Locating {
    /** What carries what [thing] holds from its own coordinates to those of what holds it, its numbers read with [parameters]. */
    fun transformOf(thing: Located, parameters: Map<String, Quantity>, refuse: (String) -> Unit = {}): Transform {
        val location = vectorOf(thing.location, Dimension.LENGTH, parameters, refuse, "location")
        val rotation = vectorOf(thing.rotation, Dimension.ANGLE, parameters, refuse, "rotation")
        val origin = vectorOf(thing.origin, Dimension.LENGTH, parameters, refuse, "origin")
        return transformOf(location, rotation, origin)
    }

    /** Where the scope [element] of [part] stands in the part, its numbers read with [parameters]; null for the part's own. */
    fun frameOf(part: Part, element: ElementId?, parameters: Map<String, Quantity>): Transform {
        val last = placed
        val placements = if (last != null && last.part === part && last.parameters === parameters) {
            last.placements
        } else {
            placementsMade++
            Placements.of(part, parameters).also { placed = Placed(part, parameters, it) }
        }
        return placements.of(element)
    }

    // Every element of the part asked last placed, with what it was placed from: each handle drawn asks on each frame of
    // a turning view, and each asking read every element's every number again (a chamfer edited on a 31-part file, a
    // quarter of the window's bytes, 2026-11-20). Parts and parameters are not changed but replaced, so the same two
    // objects place alike; a thread asking for another part places it anew.
    private class Placed(val part: Part, val parameters: Map<String, Quantity>, val placements: Placements)

    @Volatile
    private var placed: Placed? = null

    /** How many times a part's elements have been placed for [frameOf]: work, counted. */
    internal var placementsMade = 0
        private set

    /** The move that takes [origin] to [location], turned by [rotation], in radians, through it. */
    fun transformOf(location: Vec3, rotation: Vec3, origin: Vec3 = Vec3.ZERO): Transform =
        Transform.translation(location) after turnOf(rotation) after Transform.translation(Vec3.ZERO - origin)

    /** The turn [rotation], in radians: about X by its first, then Y by its second, then Z by its third. */
    fun turnOf(rotation: Vec3): Transform =
        Transform.rotation(Vec3.Z, rotation.z) after Transform.rotation(Vec3.Y, rotation.y) after Transform.rotation(Vec3.X, rotation.x)

    /** The rotation, in radians, A, B and C, that turns as [turn] does, its carry left out; each within half a turn either way. */
    fun rotationOf(turn: Transform): Vec3 {
        val (r0, r1, r2) = Triple(turn.row0, turn.row1, turn.row2)
        val b = asin((-r2.x).coerceIn(-1.0, 1.0))
        // Turned a quarter about Y, A and C turn about the same line: all of it is put in A.
        return if (abs(abs(r2.x) - 1.0) < GIMBAL) {
            Vec3(atan2(-r1.z, r1.y), b, 0.0)
        } else {
            Vec3(atan2(r2.y, r2.z), b, atan2(r1.x, r0.x))
        }
    }

    /** Three lengths in millimetres, written as a location is. */
    fun lengthsWritten(at: Vec3): List<String> = listOf(at.x, at.y, at.z).map { "${plainNumber(it)} mm" }

    /** A rotation in radians written in degrees, as a rotation is. */
    fun anglesWritten(rotation: Vec3): List<String> =
        listOf(rotation.x, rotation.y, rotation.z).map { "${plainNumber(it * DEGREES / PI)} deg" }

    /** [written], three expressions of [dimension], as numbers in the model's units; one that is not is a problem and nothing. */
    fun vectorOf(
        written: List<String>,
        dimension: Dimension,
        parameters: Map<String, Quantity>,
        refuse: (String) -> Unit = {},
        what: String = "",
    ): Vec3 {
        val values = written.zip(AXIS_LETTERS) { expression, axis ->
            evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == dimension }?.value
                ?: 0.0.also {
                    refuse("the $what $axis '$expression' is not ${if (dimension == Dimension.ANGLE) "an angle" else "a length"}")
                }
        }
        return Vec3(values[0], values[1], values[2])
    }
}

/** [value] in plain digits to nine places, no exponent, as an expression reads a number. */
fun plainNumber(value: Double): String {
    val scaled = round(abs(value) * PLACES).toLong()
    if (scaled == 0L) return "0"
    val digits = (scaled % PLACES).toString().padStart(NINE, '0').trimEnd('0')
    return (if (value < 0) "-" else "") + (scaled / PLACES) + (if (digits.isEmpty()) "" else ".$digits")
}

private val AXIS_LETTERS = listOf("x", "y", "z")
private const val DEGREES = 180.0
private const val GIMBAL = 1e-12
private const val PLACES = 1_000_000_000L
private const val NINE = 9

/**
 * The location and rotation [thing], held in [holder], takes to stand as it stood when taken out into what holds
 * [holder]: [holder]'s move after its own, as numbers, its origin kept. Read without parameters: a number a parameter
 * gives is read as the parameter stood at nothing.
 */
internal fun standingIn(thing: Located, holder: Located): Pair<List<String>, List<String>> {
    val whole = Locating.transformOf(holder, emptyMap()) after Locating.transformOf(thing, emptyMap())
    val turn = whole after Transform.translation(Locating.vectorOf(thing.origin, Dimension.LENGTH, emptyMap()))
    return Locating.lengthsWritten(turn.translation) to Locating.anglesWritten(Locating.rotationOf(turn))
}

internal fun Element.standingIn(holder: Located): Element = standingIn(this, holder).let { (at, turn) ->
    copy(location = at, rotation = turn)
}

internal fun Feature.standingIn(holder: Located): Feature = standingIn(this, holder).let { (at, turn) ->
    copy(location = at, rotation = turn)
}
