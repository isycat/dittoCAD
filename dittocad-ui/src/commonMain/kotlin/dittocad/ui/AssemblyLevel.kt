package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.evaluation.Member
import dittocad.model.evaluation.levelOf
import dittocad.model.evaluation.membersOf
import dittocad.model.evaluation.placingMember

/** The level of the document a carried part or assembly goes into: assembly [at], or the document's own where null. */
data class AssemblyLevel(val at: AssemblyId?)

/** The part or assembly [item] stands for, as a member of a level of the document; null for anything else. */
fun memberOf(item: Selection): Member? = when (item) {
    is Selection.Part -> Member.OfPart(item.id)
    is Selection.Assembly -> Member.OfAssembly(item.id)
    else -> null
}

/** Why a piece of a split cannot be carried anywhere: it stands where the split made it. */
const val PIECE_HELD = "A piece stands under the cut that made it"
const val HALF_HELD = "A half stands under the fillet or chamfer it forks from"

/** The document with the part or assembly [item] put beside the row [drop] names, at that row's level. */
internal fun Session.besideMember(item: Selection, drop: Drop.Beside): Document? {
    val member = memberOf(item) ?: return null
    val beside = memberOf(drop.beside) ?: return null
    val at = document.levelOf(beside)
    val others = document.membersOf(at) - member
    val index = others.indexOf(beside).takeIf { it >= 0 } ?: return null
    return document.placingMember(member, at, if (drop.after) index + 1 else index)
}

/** The document with the part or assembly [item] gone into the level [into] takes, last there. */
internal fun Session.movedMember(item: Selection, into: Into): Document? {
    val member = memberOf(item) ?: return null
    return document.placingMember(member, into.members?.at, Int.MAX_VALUE)
}
