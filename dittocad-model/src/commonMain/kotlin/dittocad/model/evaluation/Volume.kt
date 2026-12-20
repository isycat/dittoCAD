package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.BodyId
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * A volume of a part as evaluated: [solid] where it stands, and [own], the rigid motion that carries it from there into
 * the part's frame, null where it stands in the part already. A placed file solid is its file's solid and the motion its
 * feature places it by, never a copy of its faces laid out where it is placed. What it answers it answers in the part's
 * frame. Runtime only: nothing of it is stored.
 */
@OptIn(ExperimentalAtomicApi::class, RawPlacing::class)
class Volume private constructor(
    /** The solid where it stands: its faces, edges and vertices answer there, which [own] carries into the part. */
    val solid: Body,
    /**
     * How the solid is carried into the part's frame; null where it stands there. It may reflect: read through
     * the safe reads ([Volume.point], [Volume.direction], [Volume.surface], [Volume.curve], [Volume.plane], [bounds])
     * rather than carrying a frame or angle by hand.
     */
    @property:RawPlacing
    val own: Transform?,
    internal val closed: ClosedRim? = null,
    internal val rolled: MovedLip? = null,
) {
    internal fun afterClosure(rim: ClosedRim): Volume = Volume(solid, own, rim, rolled)

    internal fun afterRoll(lip: MovedLip): Volume = Volume(solid, own, closed, lip)

    private val laid: Body by lazy { solid.transformed(checkNotNull(own)) }

    /**
     * The solid laid out in the part's frame: itself where it stands there, else a face, edge and vertex of its own for
     * each of the solid's, moved, made once for this volume. Counted ([LaidOut]): a reader that only needs where it is
     * reads it through [own] instead.
     */
    fun laidOut(): Body = if (own == null) solid else laid.also { LaidOut.called() }

    /**
     * The solid laid out in the part's frame for one reader that lets it go when done, as a file written out does: made
     * anew each time, never kept with the volume. Counted ([LaidOut]) as [laidOut] is.
     */
    fun laidOutOnce(): Body = own?.let { solid.transformed(it).also { LaidOut.called() } } ?: solid

    /**
     * Its solid where a solid moved by [frame] stands: [solid] itself where [frame] is its own motion, else laid out
     * there, counted ([LaidOut]) as [laidOut] is: what an operation between two volumes of different motions pays.
     */
    fun inFrameOf(frame: Transform?): Body = when (frame) {
        own -> solid
        null -> laidOut()
        else -> solid.transformed(frame.inverse() after (own ?: Transform.IDENTITY)).also { LaidOut.called() }
    }

    /** [solid] standing where this one's solid stands, under the same motion: what an operation worked there makes. */
    fun withSolid(solid: Body): Volume = if (solid === this.solid) this else Volume(solid, own)

    /** It carried on by [motion], which may reflect: the same solid under [motion] after [own], nothing laid out. */
    fun carriedBy(motion: Transform): Volume {
        val placed = own?.let { motion after it } ?: motion
        return Volume(solid, placed.takeUnless { it == Transform.IDENTITY }, closed, rolled)
    }

    /** Whether [own] reflects: the volume is a mirror image of its solid. */
    val reflects: Boolean get() = own?.reflects == true

    /** Its box in the part's frame: its solid's carried by [own], no surface or curve moved to find it. */
    val bounds: Aabb get() = own?.let { Interference.placedBox(solid.bounds, it) } ?: solid.bounds

    /** About it in the part's frame: the box of the solid it is read through ([solidRead]) carried by [movedBy]. */
    fun placedBounds(): Aabb = own?.let { Interference.placedBox(solid.placedBounds(), it) } ?: solid.placedBounds()

    /** Whether it holds nothing. */
    val isEmpty: Boolean get() = solid.isEmpty

    /** The solid its whole shape is read from ([solidRead]): what every placement of it shares. */
    fun solidRead(): Body = solid.solidRead()

    /** The motion carrying [solidRead] to where it is in the part. */
    fun movedBy(): Transform = own?.let { it after solid.movedBy() } ?: solid.movedBy()

    override fun equals(other: Any?): Boolean = other is Volume && other.solid === solid && other.own == own &&
        other.closed == closed && other.rolled == rolled

    override fun hashCode(): Int = solid.hashCode() xor own.hashCode() xor closed.hashCode() xor rolled.hashCode()

    override fun toString(): String = "Volume($solid, own=$own)"

    companion object {
        /** A volume standing in its part's frame. */
        fun of(body: Body): Volume = Volume(body, null)

        /** [solid] carried into the part by [own]; standing there where [own] is null or moves nothing. */
        fun of(solid: Body, own: Transform?): Volume = Volume(solid, own?.takeUnless { it == Transform.IDENTITY })
    }
}

/**
 * These volumes added up by [add] into one volume: where all are carried alike, their solids added where they stand and
 * carried as one, nothing laid out; else each laid out once, let go, and added in the part's frame. Added in pairs, then
 * pairs of those ([Repeats.added]).
 */
@OptIn(RawPlacing::class)
fun List<Volume>.addedUp(add: (Body, Body) -> Body): Volume {
    singleOrNull()?.let { return it }
    val motions = map { it.own }.distinct()
    return if (motions.size == 1) {
        Volume.of(Repeats.added(map { it.solid }, add), motions.single())
    } else {
        Volume.of(Repeats.added(map(Volume::laidOutOnce), add))
    }
}

/** These volumes laid out in the part's frame ([Volume.laidOut]), all at once. */
fun Map<BodyId, Volume>.laidOut(): Map<BodyId, Body> = mapValues { it.value.laidOut() }

/**
 * These volumes read as bodies in the part's frame, each laid out ([Volume.laidOut]) only as it is read, going through
 * them too: for readers
 * not yet working where each solid stands. Nothing is copied to make it.
 */
fun Map<BodyId, Volume>.laidOutView(): Map<BodyId, Body> = LaidOutView(this)

private class LaidOutView(override val volumes: Map<BodyId, Volume>) :
    AbstractMap<BodyId, Body>(),
    VolumesBehind {
    override fun volumeOf(id: BodyId): Volume? = volumes[id]

    override val size: Int get() = volumes.size

    override fun isEmpty(): Boolean = volumes.isEmpty()

    override fun containsKey(key: BodyId): Boolean = key in volumes

    override fun get(key: BodyId): Body? = volumes[key]?.laidOut()

    override val keys: Set<BodyId> get() = volumes.keys

    override val entries: Set<Map.Entry<BodyId, Body>> get() = ReadEntries(volumes, Volume::laidOut)
}

/**
 * Bodies read in the part's frame that know the volume behind each: a reader that finds what it looks for by names, or
 * reads it off the solid where it stands, carries only its answer into the part ([Volume.own]).
 */
internal interface VolumesBehind {
    /** The volume behind body [id], noted as read as the body would be. */
    fun volumeOf(id: BodyId): Volume?

    /** The volumes behind them all, noted as all read. */
    val volumes: Map<BodyId, Volume>
}

/** The volume behind body [id] of these: where they know none, the body as one standing in the part. */
internal fun Map<BodyId, Body>.volumeOf(id: BodyId): Volume? = (this as? VolumesBehind)?.volumeOf(id) ?: get(id)?.let(Volume::of)

/** These volumes laid out in the part's frame ([Volume.laidOut]). */
fun Collection<Volume>.laidOut(): List<Body> = map(Volume::laidOut)

/**
 * This, made in the part's frame, carried to where a solid moved by [own] stands: itself where [own] is null. What a
 * tool is carried by to act on a placed solid where it stands; a few faces, its surfaces moved only as they are read.
 */
fun Body.carriedTo(own: Transform?): Body = own?.let { transformed(it.inverse()) } ?: this

/** Each body as a volume standing in its part's frame. */
fun Map<BodyId, Body>.asVolumes(): Map<BodyId, Volume> = mapValues { Volume.of(it.value) }

/** How often a moved volume was asked for its solid laid out ([Volume.laidOut]): never on open, draw, pick or drag. */
@OptIn(ExperimentalAtomicApi::class)
object LaidOut {
    private val calls = AtomicLong(0L)

    /** The calls so far. */
    val count: Long get() = calls.load()

    internal fun called() {
        calls.fetchAndAdd(1L)
    }
}

/**
 * Reads the raw motion a volume's solid is carried into its part by ([Volume.own]). It may reflect: a frame, axis or
 * angle carried by hand comes out turned over in a mirror image. Read a point, direction, whole surface or curve, plane
 * or box through the volume's safe reads instead; only orientation helpers that handle a reflection opt in.
 */
@RequiresOptIn(
    "the motion may reflect: read points, directions, surfaces, curves, planes and boxes through Volume's safe reads",
    RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
annotation class RawPlacing
