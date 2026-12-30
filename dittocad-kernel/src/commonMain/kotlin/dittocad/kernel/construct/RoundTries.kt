package dittocad.kernel.construct

import dittocad.kernel.check.Piercings
import dittocad.kernel.diagnostics.KERNEL_STOPPED
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.MEETINGS_KEPT
import dittocad.kernel.geometry.Recent
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over

/** The tries kept for the fillet edit running on this thread ([withRoundTries]): null outside one. */
internal expect fun ambientRoundTries(): RoundTries?

internal expect fun setAmbientRoundTries(tries: RoundTries?)

/**
 * [block] with every fillet removal, in-place resize and put-back try remembered for its duration, failures included,
 * so retries along other routes on the same solid and inputs are not repeated; nested calls share the outer edit's table.
 */
internal inline fun <T> withRoundTries(block: (RoundTries) -> T): T {
    ambientRoundTries()?.let { return block(it) }
    val own = RoundTries()
    setAmbientRoundTries(own)
    return try {
        block(own).also { own.keepClosings() }
    } finally {
        setAmbientRoundTries(null)
    }
}

/** Value key for a [Round], independent of object identity so lone and chained readings of the same fillet match. */
internal data class RoundKey(
    val face: FaceName,
    val sides: Set<Set<FaceName>>,
    val arc: Arc,
    val rails: Set<Edge>,
    val chain: Set<FaceName>,
)

internal fun Round.key(): RoundKey = RoundKey(face, setOf(sides.first, sides.second), arc, rails, chain)

/**
 * Per-edit memoization of fillet removal, closing, wedge, put-back and in-place resize tries, failures included (except
 * stack run-outs). Closings and successful face and chain removals pass to the next value.
 */
internal class RoundTries {
    sealed interface Kept {
        val body: Body
    }

    data class ClosingKey(
        override val body: Body,
        val closing: Set<FaceName>,
        val rails: Set<Edge>,
        val tips: Map<Set<FaceName>, Vec3>,
        val wider: Map<Face, BSplineSurface>,
        val tolerance: Tolerance,
    ) : Kept

    data class UnroundingKey(
        val body: Body,
        val closing: Set<FaceName>,
        val rails: Set<Edge>,
        val tips: Map<Set<FaceName>, Vec3>,
        val worked: Tolerance,
    )

    data class WedgeKey(val body: Body, val rounds: List<RoundKey>, val tolerance: Tolerance)

    data class WedgePutKey(val sharp: Body, val was: Body, val rounds: List<RoundKey>, val radius: Double, val tolerance: Tolerance)

    enum class FallbackKind { RING, CONSUMED, CURVED_WEDGE, TOPOLOGICAL_WEDGE }

    data class FallbackKey(
        val kind: FallbackKind,
        val body: Body,
        val rounds: List<RoundKey>,
        val closing: Set<FaceName>,
        val deleting: Set<FaceName>,
        val tolerance: Tolerance,
    )

    data class RemovedKey(
        val body: Body,
        val rounds: List<RoundKey>,
        val tolerance: Tolerance,
        val mode: Any,
        val lone: Boolean,
        val deleting: Set<FaceName>,
    )

    data class PutOptions(val meetingOnly: Boolean, val edgesGone: Boolean, val sized: Map<FaceName, Double>, val about: Set<FaceName>)

    data class PutKey(
        val body: Body,
        val was: Body,
        val chains: List<List<RoundKey>>,
        val radius: Double?,
        val tolerance: Tolerance,
        val options: PutOptions,
    )

    data class InPlaceMode(
        val crossed: Boolean,
        val runsOut: Boolean,
        val refilling: Boolean,
        val filling: Boolean,
        val known: Map<FaceName, RoundKey>,
    )

    data class InPlaceKey(
        val given: Body,
        val faces: Set<FaceName>,
        val radius: Double,
        val tolerance: Tolerance,
        val worked: Tolerance,
        val mode: InPlaceMode,
    )

    data class InPlaceResult(val outcome: Outcome<Body>, val couldRunOut: Boolean, val staticWallMiss: Boolean = false)

    data class GrownKey(val body: Body, val faces: Set<FaceName>, val radius: Double, val tolerance: Tolerance)

    data class ResurfaceKey(
        val body: Body,
        val asked: List<RoundKey>,
        val anewFaces: List<FaceName>,
        val radius: Double,
        val worked: Tolerance,
        val runsOut: Boolean,
    )

    val clearLines by lazy(LazyThreadSafetyMode.NONE) { Recent.forEdit<Piercings.LineSpan, Unit>(MEETINGS_KEPT) }

    private val partedRails = LinkedHashMap<Pair<Body, Set<FaceName>>, Body>()
    private val closings = LinkedHashMap<Body, MutableMap<Kept, Outcome<Body>>>()
    private val bodies = LinkedHashMap<Any, Outcome<Body>>()
    private val optionalBodies = LinkedHashMap<Any, Outcome<Body?>>()
    private val inPlaces = LinkedHashMap<InPlaceKey, InPlaceResult>()
    private val resurfaced = LinkedHashMap<ResurfaceKey, InPlaceResult>()

    fun parted(body: Body, closing: Set<FaceName>, compute: () -> Body): Body = partedRails.getOrPut(body to closing, compute)

    fun completed(key: Kept, make: () -> Outcome<Body>): Outcome<Body> {
        stillWanted()
        val result = closings[key.body]?.get(key) ?: key.body.roundClosings[key] ?: make()
        if (result is Outcome.Done) closings.getOrPut(key.body) { LinkedHashMap() }[key] = result
        return result
    }

    fun closing(key: ClosingKey, compute: () -> Outcome<Body>): Outcome<Body> {
        stillWanted()
        val current = closings.getOrPut(key.body) { LinkedHashMap() }
        current[key]?.let { return it }
        val plain = if (key.wider.isEmpty()) {
            UnroundingKey(key.body, key.closing, key.rails, key.tips, key.tolerance.over(key.body))
        } else {
            null
        }
        val made = plain?.let { bodies[it] } ?: key.body.roundClosings[key] ?: compute()
        if (cacheable(made)) {
            current[key] = made
            if (plain != null) bodies[plain] = made
        }
        return made
    }

    // Only the keys visited in this completed edit survive, including those answered by the last one.
    fun keepClosings() {
        closings.forEach { (body, answers) -> body.roundClosings = answers.toMap() }
    }

    fun body(key: Any, compute: () -> Outcome<Body>): Outcome<Body> =
        bodies[key] ?: compute().also { made -> if (cacheable(made)) bodies[key] = made }

    fun optionalBody(key: Any, compute: () -> Outcome<Body?>): Outcome<Body?> =
        optionalBodies[key] ?: compute().also { made -> if (cacheable(made)) optionalBodies[key] = made }

    fun inPlaceKept(key: InPlaceKey): InPlaceResult? = inPlaces[key]
        ?: (if (key.mode.runsOut) inPlaces[key.copy(mode = key.mode.copy(runsOut = false))]?.takeIf { !it.couldRunOut } else null)
        ?: if (key.mode.crossed || key.mode.runsOut) {
            inPlaces[key.copy(mode = key.mode.copy(crossed = false, runsOut = false))]?.takeIf { it.staticWallMiss }
        } else {
            null
        }

    fun inPlacePut(key: InPlaceKey, result: InPlaceResult) {
        if (cacheable(result.outcome)) inPlaces[key] = result
    }

    fun resurfacedKept(key: ResurfaceKey): InPlaceResult? = resurfaced[key]
        ?: if (key.runsOut) resurfaced[key.copy(runsOut = false)]?.takeIf { !it.couldRunOut } else null

    fun resurfacedPut(key: ResurfaceKey, result: InPlaceResult) {
        if (cacheable(result.outcome)) resurfaced[key] = result
    }
}

private fun cacheable(outcome: Outcome<*>): Boolean = (outcome as? Outcome.Failed)?.failure?.message?.startsWith(KERNEL_STOPPED) != true

private data class RemovedPick(override val body: Body, val faces: List<FaceName>, val tolerance: Tolerance) : RoundTries.Kept

private data class Deleted(override val body: Body, val face: FaceName, val tolerance: Tolerance) : RoundTries.Kept

// The full move chooses again whether to take the chain or face off at this distance.
internal fun RoundTries.closed(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body =
    completed(RemovedPick(body, faces.toList(), tolerance)) { Rounds.remove(body, faces, tolerance) }.orFail()

internal fun RoundTries.deleted(body: Body, face: FaceName, tolerance: Tolerance): Body? =
    completed(Deleted(body, face, tolerance)) { Heals.deleteFaces(body, setOf(face), tolerance) }.orNull()

internal fun Body.withWiderFaces(wider: Map<Face, BSplineSurface>): Body = if (wider.isEmpty()) {
    this
} else {
    val changed = wider.mapValues { (face, surface) -> listOf(Face(surface, face.forward, face.loops, face.name, face.origins)) }
    carriedBody(this, changed, emptyList())
}

internal fun RoundTries.ClosingKey.closedOver(): Outcome<Body> = withRoundTries { tries ->
    tries.closing(this) {
        RoundWork.closings++
        outcomeOf { Resurfacing(body.withWiderFaces(wider), Unrounding(closing, rails, tips), tolerance).result() }
    }
}

internal fun Wedges.removedRemembered(body: Body, rounds: List<Round>, tolerance: Tolerance): Body {
    val tries = ambientRoundTries() ?: return removed(body, rounds, tolerance)
    return tries.body(RoundTries.WedgeKey(body, rounds.map(Round::key), tolerance)) {
        outcomeOf { removed(body, rounds, tolerance) }
    }.orFail()
}

internal fun Wedges.roundedRemembered(sharp: Body, was: Body, rounds: List<Round>, radius: Double, tolerance: Tolerance): Body {
    val tries = ambientRoundTries() ?: return rounded(sharp, was, rounds, radius, tolerance)
    return tries.body(RoundTries.WedgePutKey(sharp, was, rounds.map(Round::key), radius, tolerance)) {
        outcomeOf { rounded(sharp, was, rounds, radius, tolerance) }
    }.orFail()
}
