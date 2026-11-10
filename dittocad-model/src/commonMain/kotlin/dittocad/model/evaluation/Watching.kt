package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId

/**
 * One thing a feature's computation saw of the bodies it was given. Its result stands for as long as everything it saw
 * still holds, so a feature is computed anew only when a body it read changes: not when one it only looked past does.
 */
internal sealed interface Seen {
    /** Whether this still holds of [bodies], each with its cache identity in [identities]; boxes are compared within [linear]. */
    fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double): Boolean

    /** Body [id] was read, as the body of cache identity [identity]; or was found not to be there, where that is null. */
    data class Is(val id: BodyId, val identity: String?) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) = identities[id] == identity
    }

    /** The bodies there were those named [ids], whatever their shapes. */
    data class Ids(val ids: Set<BodyId>) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) = bodies.keys == ids
    }

    /** Body [id] lay clear of [box], so whatever fills the box left it alone. */
    data class Clear(val id: BodyId, val box: Aabb) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) =
            bodies[id]?.let { !it.bounds.overlaps(box, linear) } ?: false
    }
}

/**
 * The bodies a feature's computation is given, noting in [seen] what it reads of them: a body it takes, which bodies
 * there are, or all of them where it goes through them one by one. [clearOf] asks the least: that a body keeps out of a box.
 */
internal class Watched(private val bodies: Map<BodyId, Body>, private val identities: Map<BodyId, String>, private val linear: Double) :
    Map<BodyId, Body> {
    val seen = LinkedHashSet<Seen>()

    override val size: Int get() = keys.size

    override fun isEmpty(): Boolean = keys.isEmpty()

    override fun containsKey(key: BodyId): Boolean = bodies.containsKey(key).also { seen += Seen.Is(key, identities[key]) }

    override fun containsValue(value: Body): Boolean = values.contains(value)

    override fun get(key: BodyId): Body? = bodies[key].also { seen += Seen.Is(key, identities[key]) }

    override val keys: Set<BodyId> get() = bodies.keys.also { seen += Seen.Ids(it.toSet()) }

    override val values: Collection<Body> get() = bodies.values.also { all() }

    override val entries: Set<Map.Entry<BodyId, Body>> get() = bodies.entries.also { all() }

    private fun all() {
        seen += Seen.Ids(bodies.keys.toSet())
        bodies.keys.forEach { seen += Seen.Is(it, identities[it]) }
    }

    /** Whether body [id] keeps clear of [box]; noted as that alone, so the body may change as long as it still does. */
    fun clearOf(id: BodyId, box: Aabb): Boolean {
        val clear = bodies[id]?.let { !it.bounds.overlaps(box, linear) } ?: return false
        if (clear) seen += Seen.Clear(id, box)
        return clear
    }
}

/** What a feature's computation made, with all it saw of the bodies it was given; [key] names it in the cache. */
internal class Remembered<T>(val key: String, val seen: List<Seen>, val made: T)
