package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.model.document.Document
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PartPlace

/**
 * Whether each piece of a document's joints holds where its parts stand ([Dragging]): the pieces that cannot, which stop
 * any drag of a part outside them, and those holding a pattern copy, asked again at each step. Kept from one drag to the
 * next, a piece is asked again only where one of its parts was placed otherwise or made anew since, so a drag begins
 * for the cost of the pieces that changed, never by solving every joint.
 */
class HeldPieces private constructor(
    private val read: Read,
    // Each part a joint holds, by the piece it is in.
    private val pieceOf: Map<PartId, Piece>,
    internal val blocked: Set<Piece>,
    internal val copied: Set<Piece>,
) {
    /** A piece: its parts, whether its joints hold where they stand, and whether it holds a pattern copy. */
    internal class Piece(val parts: Set<PartId>, val holds: Boolean, val copied: Boolean)

    /** What the answers were found for: the document's joints, patterns and places, its values and what its parts were made as. */
    private class Read(document: Document, val parameters: Map<String, Quantity>, val made: Map<PartId, *>?) {
        private val boards = document.knownBoards
        val joints: List<Joint> = document.joints
        val patterns: List<PartPattern> = document.patterns
        val places: List<PartPlace> = document.places
        val placesByPart: Map<PartId, PartPlace> = document.placesByPart

        /** The parts placed otherwise or made anew in [document] since; null where that is not known, or anything else changed. */
        fun changedIn(document: Document, parameters: Map<String, Quantity>, now: Map<PartId, *>?): Set<PartId>? {
            if (document.knownBoards !== boards || document.joints !== joints || document.patterns !== patterns) return null
            if (parameters != this.parameters) return null
            val moved = if (document.places === places) emptySet() else document.placesByPart.changedFrom(placesByPart) ?: return null
            val remade = now?.let { made?.let(now::changedFrom) } ?: return null
            return moved + remade
        }
    }

    /** How many pieces were asked whether they hold to find these: work, counted. */
    var piecesAsked: Int = 0
        private set

    companion object {
        /**
         * Whether each piece of [document]'s joints holds, each found by [answer] from a part of it, with [parameters]
         * the document's values and its parts made as [made] says; where [before] was found for an earlier document,
         * only the pieces of parts placed otherwise or made anew since are asked again.
         */
        internal fun of(
            document: Document,
            parameters: Map<String, Quantity>,
            made: Map<PartId, *>?,
            before: HeldPieces?,
            answer: (PartId) -> Piece,
        ): HeldPieces {
            val changed = before?.read?.changedIn(document, parameters, made)
            if (before != null && changed != null) return before.again(document, parameters, made, changed, answer)
            val pieces = LinkedHashMap<PartId, Piece>()
            for (joint in document.joints) {
                for (end in listOf(joint.a.part, joint.b.part)) {
                    if (end in pieces) continue
                    val piece = answer(end)
                    piece.parts.forEach { pieces[it] = piece }
                }
            }
            val all = pieces.values.toSet()
            return HeldPieces(
                Read(document, parameters, made),
                pieces,
                all.filterTo(LinkedHashSet(), ::stops),
                all.filterTo(LinkedHashSet(), Piece::copied),
            )
                .also { it.piecesAsked = all.size }
        }

        // Whether [piece] stops a drag of any part outside it: it holds no pattern copy and its joints cannot hold.
        private fun stops(piece: Piece) = !piece.copied && !piece.holds
    }

    /**
     * These answers carried on to [document], where only [changed] were placed otherwise or made anew: the pieces they
     * were in, and any piece they come to join, asked again; every other piece's answer kept.
     */
    private fun again(
        document: Document,
        parameters: Map<String, Quantity>,
        made: Map<PartId, *>?,
        changed: Set<PartId>,
        answer: (PartId) -> Piece,
    ): HeldPieces {
        val gone = changed.mapNotNullTo(LinkedHashSet(), pieceOf::get)
        if (gone.isEmpty()) return HeldPieces(Read(document, parameters, made), pieceOf, blocked, copied)
        val again = LinkedHashSet<PartId>().also { parts -> gone.forEach { parts += it.parts } }
        val changes = LinkedHashMap<PartId, Piece?>()
        val added = ArrayList<Piece>()
        for (part in again) {
            if (part in changes) continue
            val piece = answer(part)
            added += piece
            for (each in piece.parts) {
                pieceOf[each]?.let(gone::add)
                changes[each] = piece
            }
        }
        // A part of a piece gone that no piece asked again holds is held by no joint now.
        gone.forEach { piece -> piece.parts.forEach { if (it !in changes) changes[it] = null } }
        return HeldPieces(
            Read(document, parameters, made),
            pieceOf.edited(changes),
            swapped(blocked, gone, added.filter(::stops)),
            swapped(copied, gone, added.filter(Piece::copied)),
        ).also { it.piecesAsked = added.size }
    }

    // [pieces] with those [gone] taken out and [added] put in: the very same set where neither changes it.
    private fun swapped(pieces: Set<Piece>, gone: Set<Piece>, added: List<Piece>): Set<Piece> =
        if (gone.none { it in pieces } && added.isEmpty()) pieces else pieces - gone + added
}
