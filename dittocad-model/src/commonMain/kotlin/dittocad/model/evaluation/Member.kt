package dittocad.model.evaluation

import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId

/** A part or an assembly, as one of what a level of the document holds. */
sealed interface Member {
    data class OfPart(val id: PartId) : Member

    data class OfAssembly(val id: AssemblyId) : Member
}

/**
 * What level [at] of the document holds, assembly [at] or the document's own level where null, in the order it is
 * listed: by place, and where equal parts before assemblies, each in the order the document holds them.
 */
fun Document.membersOf(at: AssemblyId?): List<Member> = levels()[at].orEmpty()

/** What each level of the document holds, as [membersOf] lists it, found in one pass over the document. */
fun Document.levels(): Map<AssemblyId?, List<Member>> {
    val held = parts.map { Held(it.assembly, it.place, 0, Member.OfPart(it.id)) } +
        assemblies.map { Held(it.parent, it.place, 1, Member.OfAssembly(it.id)) }
    // A stable sort: equal places and kinds keep the document's own order.
    return held.groupBy { it.at }.mapValues { (_, level) -> level.sortedWith(compareBy({ it.place }, { it.kind })).map { it.member } }
}

private data class Held(val at: AssemblyId?, val place: Int, val kind: Int, val member: Member)

/** The level [member] is in: its assembly, or null for the document's own level; null too where it is not there. */
fun Document.levelOf(member: Member): AssemblyId? = when (member) {
    is Member.OfPart -> parts.firstOrNull { it.id == member.id }?.assembly
    is Member.OfAssembly -> assemblies.firstOrNull { it.id == member.id }?.parent
}

/**
 * The document with [member] moved into level [at] and listed there at [index] among what else it holds, every member of
 * that level given the place of where it is then listed; null where nothing would change, or [at] cannot hold it (an
 * assembly inside itself, a linked assembly's own).
 */
fun Document.placingMember(member: Member, at: AssemblyId?, index: Int): Document? {
    val moved = when (member) {
        is Member.OfPart -> if (levelOf(member) == at) this else movingPart(member.id, at)
        is Member.OfAssembly -> if (levelOf(member) == at) this else movingAssembly(member.id, at)
    }
    if (moved.levelOf(member) != at) return null
    val others = moved.membersOf(at) - member
    val wanted = others.toMutableList().apply { add(index.coerceIn(0, others.size), member) }
    if (moved === this && wanted == membersOf(at)) return null
    val placeOf = wanted.withIndex().associate { (place, it) -> it to place }
    return moved.copy(
        parts = moved.parts.map { part -> placeOf[Member.OfPart(part.id)]?.let { part.copy(place = it) } ?: part },
        assemblies = moved.assemblies.map { held -> placeOf[Member.OfAssembly(held.id)]?.let { held.copy(place = it) } ?: held },
    )
}
