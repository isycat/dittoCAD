package dittocad.model.evaluation

import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId

/**
 * What the steps after the step edited last saw of the volumes and touched, as an evaluation that went through them
 * found ([Through]): told for a change of that step's volumes alone whether any of them reads it. A body read by its
 * cache identity is looked up by its id; what holds of every volume but those met, as a cut's clearance does, is held
 * against the volumes changed; what reads how far all of them reach, and an element taken in, is read again always.
 */
internal class Later {
    private val reading = HashMap<BodyId, MutableList<Seen>>()
    private val beside = ArrayList<Seen>()
    private val touched = HashSet<BodyId>()

    // Whether a later step read what no change of one volume can be told apart from: how far all reach, or an element.
    private var readsAll = false

    /** A later step applied a result that saw [seen] and touched those volumes [made] and [removed]. */
    fun saw(seen: List<Seen>, made: Set<BodyId>, removed: List<BodyId>) {
        touched += made
        touched += removed
        seen.forEach { each ->
            when (each) {
                is Seen.Is -> reading.getOrPut(each.id, ::ArrayList) += each
                // Which volumes there are is the same where the edit makes and removes the same.
                is Seen.Ids -> Unit
                is Seen.Apart, is Seen.Only -> beside += each
                is Seen.Measured -> readsAll = true
            }
        }
    }

    /** A later step takes an element in, which reads the volumes around it by links. */
    fun tookIn() {
        readsAll = true
    }

    /**
     * Whether every later step holds as it did where only the volumes named [changed] are other than they were, now
     * as [bodies] and [identities] have them: none of them touched by a later step, read by one, or reaching where one
     * looked past them. Boxes are compared within [linear].
     */
    fun leaves(changed: Set<BodyId>, bodies: Map<BodyId, Volume>, identities: Map<BodyId, String>, linear: Double): Boolean {
        if (readsAll || changed.any { it in touched }) return false
        return changed.all { id -> reading[id].orEmpty().all { it.holdsBeside(bodies, identities, linear, changed) } } &&
            beside.all { it.holdsBeside(bodies, identities, linear, changed) }
    }
}

/**
 * What one step wrote into a ledger's maps, by map: the keys it gave a value, took away or added, and how many problems
 * it added. Two results of a step that write the same keys leave every later step's keys where they were.
 */
internal data class Writes(val keys: List<Set<Any?>>, val problems: Int)
