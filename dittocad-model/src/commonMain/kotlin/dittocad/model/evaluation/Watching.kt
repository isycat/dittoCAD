package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId

/**
 * One thing a feature's computation saw of the bodies it was given. Its result stands for as long as everything it saw
 * still holds, so a feature is computed anew only when a body it read changes: not when one it only looked past does.
 */
internal sealed interface Seen {
    /** Whether this still holds of [bodies], each with its cache identity in [identities]; boxes are compared within [linear]. */
    fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double): Boolean

    /**
     * Whether this still holds of [bodies], given that it held of them as they were but for those named [changed], which
     * may have changed, come or gone since: only those need be looked at, where what was seen can be told of each alone.
     */
    fun holdsBeside(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double, changed: Set<BodyId>): Boolean =
        holds(bodies, identities, linear)

    /** Body [id] was read, as the body of cache identity [identity]; or was found not to be there, where that is null. */
    data class Is(val id: BodyId, val identity: String?) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) = identities[id] == identity

        override fun holdsBeside(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double, changed: Set<BodyId>) =
            id !in changed || identities[id] == identity
    }

    /** The bodies there were those named [ids], whatever their shapes. */
    data class Ids(val ids: Set<BodyId>) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) = bodies.keys == ids

        override fun holdsBeside(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double, changed: Set<BodyId>) =
            changed.all { (it in bodies) == (it in ids) }
    }

    /**
     * Every body but those named [met] lay clear of [box], so whatever fills the box left them alone: they may change,
     * come and go, as long as none reaches into the box.
     */
    data class Apart(val box: Aabb, val met: Set<BodyId>) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) =
            bodies.all { (id, body) -> id in met || !body.bounds.overlaps(box, linear) }

        override fun holdsBeside(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double, changed: Set<BodyId>) =
            changed.all { id -> id in met || bodies[id]?.bounds?.overlaps(box, linear) != true }
    }

    /**
     * Of the bodies there, only those named [took] had what was looked for, [what]: each of the rest was [passed] as it
     * was then, by its cache identity, and holds no more of it now, changed or new, as [has] tells.
     */
    class Only(
        private val what: String,
        private val took: Set<BodyId>,
        private val passed: Map<BodyId, String?>,
        private val has: (BodyId, Body) -> Boolean,
    ) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) =
            bodies.all { (id, body) -> passes(id, body, identities) }

        override fun holdsBeside(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double, changed: Set<BodyId>) =
            changed.all { id -> bodies[id]?.let { passes(id, it, identities) } != false }

        private fun passes(id: BodyId, body: Body, identities: Map<BodyId, String>) =
            id in took || (id in passed && identities[id] == passed[id]) || !has(id, body)

        // What names a result in the cache: the bodies passed by are no part of it, since they are no part of the result.
        override fun toString() = "Only($what, $took)"
    }

    /**
     * Of all the bodies there together, only what [measure] makes of the box they lie in was read, [what] naming it and
     * [value] what it came to: how far they reach along a line, say. Any of them may change, come or go while it comes
     * to the same; and where that box is kept as they do ([Reach]), no volume is looked at to tell ([holdsIn]).
     */
    class Measured(private val what: String, private val value: Any, private val measure: (Aabb?) -> Any) : Seen {
        override fun holds(bodies: Map<BodyId, Body>, identities: Map<BodyId, String>, linear: Double) = holdsIn(boxOf(bodies.values))

        /** Whether it still holds of bodies that lie together in [box]; of none, where that is null. */
        fun holdsIn(box: Aabb?): Boolean = measure(box) == value

        override fun toString() = "Measured($what, $value)"
    }
}

/**
 * The bodies a feature's computation is given, noting in [seen] what it reads of them: a body it takes, which bodies
 * there are, or all of them where it goes through them one by one. [apartFrom] and [having] ask the least: that the
 * bodies it did not take keep out of a box, or still have nothing it looks for.
 */
internal class Watched(
    private val bodies: Map<BodyId, Body>,
    private val identities: Map<BodyId, String>,
    private val linear: Double,
    /** The box of volumes that are not among these and lie about them all the same: those of a part's other chains ([Ahead]). */
    private val around: Aabb? = null,
    /** By composite element, the volumes its Combine children joined, each with those it took in ([Evaluation.joins]). */
    private val joins: Map<ElementId, Map<BodyId, Set<BodyId>>> = emptyMap(),
) : Map<BodyId, Body> {
    val seen = LinkedHashSet<Seen>()

    /**
     * The volume that took body [id] in, where an element's Combine children joined it into another, noted as read: a
     * link to a face of [id] finds that face there. Looked for only where [id] is not there, among the joins alone.
     */
    fun takingIn(id: BodyId): Body? =
        joins.values.firstNotNullOfOrNull { joined -> joined.entries.firstOrNull { id in it.value }?.key }?.let(::get)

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

    /** The names of the bodies there, noting nothing: what is made of each is noted as it is read, or by [apartFrom]. */
    val named: Set<BodyId> get() = bodies.keys

    /** Whether body [id] keeps clear of [box], noting nothing: [apartFrom] notes it of all such bodies at once. */
    fun clearOf(id: BodyId, box: Aabb): Boolean = bodies[id]?.let { !it.bounds.overlaps(box, linear) } ?: false

    /**
     * Notes that every body [decided] to lie apart from [box] keeps clear of it, and no other: so each may change, and
     * others come, as long as none reaches into the box.
     */
    fun apartFrom(box: Aabb, decided: List<TargetDecision>) {
        seen += Seen.Apart(box, bodies.keys - decided.filter { it.reason == TargetReason.APART }.mapTo(HashSet()) { it.body })
    }

    /**
     * The bodies that have what [has] looks for, [what] naming it in the cache: each noted as read, and of the rest
     * only that they have none of it, so one of them changed is looked at again and nothing more is computed anew.
     */
    fun having(what: String, has: (BodyId, Body) -> Boolean): Map<BodyId, Body> {
        val took = bodies.filter { (id, body) -> has(id, body) }
        took.keys.forEach { seen += Seen.Is(it, identities[it]) }
        seen += Seen.Only(what, took.keys.toSet(), (bodies.keys - took.keys).associateWith { identities[it] }, has)
        return took
    }

    /** What [measure] makes of the box all the bodies there lie in together, [what] naming it in the cache: noted as that value alone. */
    fun <T : Any> measured(what: String, measure: (Aabb?) -> T): T =
        measure(listOfNotNull(boxOf(bodies.values), around).reduceOrNull(Aabb::union)).also { seen += Seen.Measured(what, it, measure) }
}

/**
 * [all], with a volume an element's Combine children took into another found in [watched] as the one that took it in:
 * the bodies a link finds its face among, a face linked before the join found where the join left it.
 */
internal class Linkable(val all: Map<BodyId, Body>, private val watched: Watched) : Map<BodyId, Body> by all {
    override fun get(key: BodyId): Body? = all[key] ?: watched.takingIn(key)
}

// These bodies as watched, where they are, read through the links among them too.
private val Map<BodyId, Body>.watched: Watched? get() = this as? Watched ?: (this as? Linkable)?.all as? Watched

/** The bodies of these that have what [has] looks for; noted as [Watched.having] notes it where they are watched. */
internal fun Map<BodyId, Body>.having(what: String, has: (BodyId, Body) -> Boolean): Map<BodyId, Body> =
    watched?.having(what, has) ?: filter { (id, body) -> has(id, body) }

/** What [measure] makes of the box these bodies lie in together; noted as [Watched.measured] notes it where they are watched. */
internal fun <T : Any> Map<BodyId, Body>.measured(what: String, measure: (Aabb?) -> T): T =
    watched?.measured(what, measure) ?: measure(boxOf(values))

/**
 * What a feature's computation made, with all it saw of the bodies it was given and the names it had for what it reads,
 * [named]; [key] names it in the cache.
 */
internal class Remembered<T>(val key: String, val seen: List<Seen>, val made: T, val named: List<String?> = emptyList()) {
    /** Where it was last found to hold, and what it left there. */
    val leads = Leads()
}

/**
 * Which state of the volumes a result was last applied in and the state it left them in, states told apart by number:
 * what it does to them follows from them and from it alone, so met in that state again it holds as it did, without
 * another look at any volume, and leaves the same state behind. An evaluation that changes nothing before a step
 * so looks at no volume for it, however many there are.
 */
internal class Leads {
    private var from = NOWHERE
    private var to = NOWHERE

    /** Whether [state] is the one it was last applied in. */
    fun from(state: Int): Boolean = from == state

    /** The state it was last applied in; none before it was. */
    val source: Int get() = from

    /** The state it leaves [state] in: the one it left it in last time, else a [fresh] one. */
    fun on(state: Int, fresh: () -> Int): Int {
        if (from != state) {
            from = state
            to = fresh()
        }
        return to
    }

    private companion object {
        const val NOWHERE = -1
    }
}

/** The steps that made the volumes these saw of: each read, and each met where the rest lay clear of a box. */
internal fun List<Seen>.makersMet(): Set<FeatureId> = flatMap { seen ->
    when (seen) {
        is Seen.Is -> listOfNotNull(seen.id.takeIf { seen.identity != null })
        is Seen.Apart -> seen.met
        else -> emptyList()
    }
}.mapTo(HashSet()) { it.creator }
