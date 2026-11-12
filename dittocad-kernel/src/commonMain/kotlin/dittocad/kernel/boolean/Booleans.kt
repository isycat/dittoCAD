package dittocad.kernel.boolean

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.touches
import dittocad.numbers.Message
import kotlin.math.abs

enum class BooleanKind { UNION, SUBTRACTION, INTERSECTION }

/**
 * Booleans of two solids. The target keeps its face names; faces the tool adds keep the tool's. They are worked out at
 * the tolerance given, or as coarsely as the solids' own edges lie on their faces ([over]).
 */
object Booleans {
    fun union(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) = apply(BooleanKind.UNION, target, tool, tolerance)

    fun subtract(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) =
        apply(BooleanKind.SUBTRACTION, target, tool, tolerance)

    fun intersect(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) =
        apply(BooleanKind.INTERSECTION, target, tool, tolerance)

    fun apply(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { BooleanOperation(kind, target, tool, tolerance.over(target, tool)).run() }

    /** The Boolean with every split face classified by a point of its own, to check that spreading changes nothing. */
    internal fun classifyingEachFace(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { BooleanOperation(kind, target, tool, tolerance.over(target, tool), spreading = false).run() }
}

/** Where a split face of one operand lies relative to the other operand. */
private enum class Side { INSIDE, OUTSIDE, SHARED_SAME, SHARED_OPPOSITE }

private class BooleanOperation(
    val kind: BooleanKind,
    val target: Body,
    val tool: Body,
    val tolerance: Tolerance,
    val spreading: Boolean = true,
) {
    fun run(): Body {
        if (target.isEmpty || tool.isEmpty || !target.bounds.overlaps(tool.bounds, tolerance.linear)) return disjoint()
        val arrangement = Arrangement(target, tool, tolerance)
        val targetPieces = target.faces.flatMap { parent -> arrangement.split(parent).map { it to parent.name } }
        val toolPieces = tool.faces.flatMap { parent -> arrangement.split(parent).map { it to parent.name } }
        val targetSides = sides(targetPieces.map { it.first }, tool, arrangement.cutEdges)
        val toolSides = sides(toolPieces.map { it.first }, target, arrangement.cutEdges)
        val fromTarget = targetPieces.filter { (piece, _) -> keepsTargetFace(targetSides.getValue(piece)) }
        val fromTool = toolPieces.mapNotNull { (piece, parent) -> toolFace(piece, toolSides.getValue(piece))?.let { it to parent } }
        val kept = withParentNames(fromTarget + fromTool)
        if (kept.isEmpty()) return Body.EMPTY
        val manifold = separateAtSharedEdges(kept)
        requireManifold(manifold)
        val body = separateShellVertices(Body(Simplifier(tolerance).run(manifold)))
        val findings = BodyCheck.findings(body, tolerance)
        if (findings.isNotEmpty()) {
            fail(
                FailureKind.INVALID_RESULT,
                Message.of("the ${kind.name.lowercase()} produced an invalid solid: ") + Message.joined(findings.map { it.said }, "; "),
                at = findings.mapNotNull { it.at },
                faces = findings.flatMap { it.faces },
            )
        }
        return body
    }

    /** A face of which only one piece is kept has only lost area: the piece keeps the face's own name. */
    private fun withParentNames(pieces: List<Pair<Face, FaceName>>): List<Face> {
        val survivors = pieces.groupingBy { it.second }.eachCount()
        return pieces.map { (piece, parent) ->
            if (survivors.getValue(parent) == 1 && piece.name != parent) {
                Face(piece.surface, piece.forward, piece.loops, parent, piece.origins)
            } else {
                piece
            }
        }
    }

    private fun disjoint(): Body = when (kind) {
        BooleanKind.UNION -> Body(target.faces + tool.faces)
        BooleanKind.SUBTRACTION -> target
        BooleanKind.INTERSECTION -> Body.EMPTY
    }

    private fun keepsTargetFace(side: Side): Boolean = when (kind) {
        BooleanKind.UNION -> side == Side.OUTSIDE || side == Side.SHARED_SAME
        BooleanKind.SUBTRACTION -> side == Side.OUTSIDE || side == Side.SHARED_OPPOSITE
        BooleanKind.INTERSECTION -> side == Side.INSIDE || side == Side.SHARED_SAME
    }

    private fun toolFace(face: Face, side: Side): Face? = when {
        kind == BooleanKind.UNION && side == Side.OUTSIDE -> face
        kind == BooleanKind.INTERSECTION && side == Side.INSIDE -> face
        kind == BooleanKind.SUBTRACTION && side == Side.INSIDE ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)

        else -> null
    }

    /**
     * Where each of one operand's split faces lies relative to [other]. A face classified by a point of its own passes an
     * inside or outside on to the faces it meets across an edge that neither a cut nor [other]'s boundary touches: near
     * such an edge [other] lies wholly to one side, so the faces on both sides of it lie alike. One point classifies each
     * stretch of faces no cut crosses.
     */
    private fun sides(pieces: List<Face>, other: Body, cuts: Set<Edge>): Map<Face, Side> {
        val byEdge = HashMap<Edge, MutableList<Face>>()
        pieces.forEach { piece -> piece.edges.forEach { byEdge.getOrPut(it) { ArrayList(2) } += piece } }
        val clear = HashMap<Edge, Boolean>()
        val sides = HashMap<Face, Side>()
        fun spread(seed: Face, side: Side) {
            sides[seed] = side
            val frontier = ArrayDeque(listOf(seed))
            while (frontier.isNotEmpty()) {
                frontier.removeFirst().edges
                    .filter { edge -> clear.getOrPut(edge) { edge !in cuts && !other.touches(edge.midpoint, tolerance) } }
                    .flatMap(byEdge::getValue)
                    .filter { it !in sides }
                    .forEach { next ->
                        sides[next] = side
                        frontier += next
                    }
            }
        }
        val unproven = ArrayList<Face>()
        pieces.forEach { seed ->
            if (seed in sides) return@forEach
            when (val side = sideOf(seed, other)) {
                null -> unproven += seed
                Side.INSIDE, Side.OUTSIDE -> if (spreading) spread(seed, side) else sides[seed] = side
                else -> sides[seed] = side
            }
        }
        unproven.firstOrNull { it !in sides }?.let(::unclassifiable)
        return sides
    }

    /** Classifies a split face by a point of its interior, against the other operand, or null where no point proves it. */
    private fun sideOf(face: Face, other: Body): Side? =
        face.interiorPoints().take(SAMPLE_LIMIT).firstNotNullOfOrNull { sideAt(face, it, other) }

    private fun unclassifiable(face: Face): Nothing = fail(
        FailureKind.UNCLASSIFIABLE_REGION,
        "no interior point of ${face.name} could be classified without touching the other solid's boundary",
        at = face.interiorPoints().take(1),
        faces = listOf(face.name),
    )

    /**
     * Where [point] of [face] lies relative to [other], or null where it proves nothing: on the other's boundary, or where
     * a face of the other only touches this one there, on a surface it does not share.
     */
    private fun sideAt(face: Face, point: Vec3, other: Body): Side? {
        val sharing = other.faceTree.holding(point, tolerance.linear).map(other.faces::get)
            .filter { abs(it.surface.signedDistance(point)) <= tolerance.linear }
            .map { it to it.locate(point, tolerance) }
            .filter { it.second != Containment.OUTSIDE }
        val touching = sharing.any { (other, _) -> !other.surface.coincidesWith(face.surface, tolerance, point) }
        if (touching || sharing.any { it.second == Containment.BOUNDARY }) return null
        val shared = sharing.firstOrNull()?.first ?: return outsideOrInside(point, other)
        val alignment = face.normalAt(point) dot shared.normalAt(point)
        return when {
            abs(alignment) < PARALLEL -> null
            alignment > 0.0 -> Side.SHARED_SAME
            else -> Side.SHARED_OPPOSITE
        }
    }

    private fun outsideOrInside(point: Vec3, other: Body): Side? = when (other.locate(point, tolerance)) {
        Containment.INSIDE -> Side.INSIDE
        Containment.OUTSIDE -> Side.OUTSIDE
        Containment.BOUNDARY -> null
    }

    private fun requireManifold(faces: List<Face>) {
        val crowded = usesOf(faces).filterValues { it.size != 2 }
        if (crowded.isEmpty()) return
        fail(
            FailureKind.NON_MANIFOLD_RESULT,
            Message.of("the result would meet itself along ${crowded.size} edge(s), where more than two faces share an edge"),
            at = crowded.keys.map { it.midpoint },
            faces = crowded.values.flatten().map { it.first.name }.distinct(),
            fix = Message.say("move the operands so they overlap by more than {} or stay apart", Message.Size.Length(tolerance.linear)),
        )
    }

    private companion object {
        const val SAMPLE_LIMIT = 16
        const val PARALLEL = 1.0 - 1e-9
    }
}
