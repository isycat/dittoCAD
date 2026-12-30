package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.renamed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * Fillets on both edges of a step, the convex one and the concave one along either side of the face between them, too
 * large to lie side by side on that face: the two rounds run into each other instead, each still touching the face
 * beyond its own edge, and touch each other along a line, leaving nothing of the face between. In section the round of
 * the convex edge and the round of the concave edge are an S. They are laid as one after the other is ([StepSection]):
 * the concave edge's round rests on the step's face, or on the convex edge where the face is narrower than it reaches,
 * and the convex edge's round touches it.
 *
 * Both rounds touch, where they meet, the one plane or cone through that line: their common tangent. With the step's
 * face leant to it ([tilted]), each round is the ordinary fillet of its edge, and their contacts on the leant face are
 * that one line. The section is solved once, so the step is one whose section is the same all along it: straight
 * parallel edges between planes, or circles about one axis between faces turned about it, along one edge or a chain of
 * them. Along a step whose width changes along it, one closed edge either side or one edge either side from one face
 * across it to another, the rounds are made outright, laid so at every place along it where they have no room side
 * by side, and each the ordinary round where they have ([ChangingStep]); so too round a ring of several edges either
 * side whose faces beyond run smoothly into each other ([ChainStep]).
 * Across any other step whose width or angles change along it they are not built yet, and are refused: each made on
 * its own, the concave one was left hanging over a groove the convex one cut under the step's face.
 */
internal class RoundsAcrossSteps(
    private val body: Body,
    private val tolerance: Tolerance,
    private val outsideFirst: Set<Edge> = emptySet(),
) {
    /**
     * [body] with each such step's face leant, and the radius of each edge of it that takes the place of one asked:
     * none for the edges of a step whose rounds are made in it already.
     */
    class Tilted(val body: Body, val radii: Map<Edge, Double>, private val names: Map<String, String>) {
        /**
         * [made], the body's blend, with each round along a piece of a step's face named after the step's face itself, as
         * the round of the edge asked for is: the pieces a step that turns corners leans in have names of their own.
         */
        fun named(made: Body): Body = if (names.isEmpty()) {
            made
        } else {
            made.renamed { name ->
                names.entries.firstOrNull { name.value.startsWith(it.key) }?.let { FaceName(it.value + name.value.removePrefix(it.key)) }
                    ?: name
            }
        }
    }

    /**
     * A [body] with steps' faces leant, and the edges that took the place of edges asked for where their faces' names do
     * not tell; or with steps' [rounds] made outright.
     */
    private class Leant(
        val body: Body,
        val moved: Map<Edge, Edge>,
        val names: Map<String, String> = emptyMap(),
        val rounds: Set<FaceName> = emptySet(),
    )

    /**
     * The step between [outer] and [inner] across [between], with its [convex] and [concave] edges, the [sizes] of their
     * rounds, and the [lean] of its face: none where its section changes along it.
     */
    private class Step(
        val convex: Edge,
        val concave: Edge,
        faces: List<FaceName>,
        val lean: Lean?,
        val sizes: ChangingStep.Sizes,
        val passes: Boolean,
    ) {
        val outer: FaceName = faces[0]
        val between: FaceName = faces[1]
        val inner: FaceName = faces[2]
    }

    /** How far a step's leant face runs back from its edges. */
    private class Lean(
        /** Back along the face between from the convex edge, and from the concave one. */
        val fromConvex: Double,
        val fromConcave: Double,
        /** Back along the face beyond the convex edge, and the one beyond the concave edge. */
        val alongOuter: Double,
        val alongInner: Double,
    ) {
        /** Whether [other] is this lean, to within [tolerance]. */
        fun near(other: Lean?, tolerance: Double): Boolean = other != null &&
            listOf(
                fromConvex - other.fromConvex,
                fromConcave - other.fromConcave,
                alongOuter - other.alongOuter,
                alongInner - other.alongInner,
            )
                .all { abs(it) <= tolerance }
    }

    /**
     * The body to fillet in place of [body] where rounds of [radii] pass each other on a step's face, made with cuts
     * called [name]; null where none do, or where a step's face cannot lean so.
     */
    fun tilted(radii: Map<Edge, Double>, name: String): Tilted? {
        // The steps across one face are the pieces of one step that runs on round its corners.
        val steps = steps(radii).groupBy { it.between }.values.toList()
        // A face between two steps leans for one of them only.
        val faces = steps.flatMap { pieces -> pieces.flatMap { listOf(it.outer, it.inner) }.distinct() + pieces.first().between }
        if (steps.isEmpty() || faces.distinct().size != faces.size) return null
        val leant = steps.fold(Leant(body, emptyMap())) { so, pieces ->
            val on = so.body
            val lean =
                pieces.map { it.lean }.takeIf { leans -> leans.all { it != null && it.near(leans.first(), tolerance.linear) } }?.first()
            val laid = if (lean != null) lean(on, pieces, lean, name) ?: refused(pieces, short = true) else around(on, pieces, name)
            val ended =
                lean != null && radii.keys.any { edge -> body.facesOn(edge).map(Face::name).let { (a, b) -> endAt(pieces, a, b) } != null }
            val made = if (ended) roundedFirst(laid, pieces, radii, name) else laid
            Leant(made.body, so.moved + made.moved, so.names + made.names, so.rounds + made.rounds)
        }
        val now = radii.flatMap { (edge, radius) ->
            val took =
                leant.moved[edge]?.let(::listOf)
                    ?: body.facesOn(edge).map(Face::name).let { (a, b) ->
                        Blends.edgesBetween(leant.body, a, b) + profile(leant, steps.flatten(), a, b)
                    }
            took.map { it to radius }
        }.toMap()
        return Tilted(leant.body, now, leant.names)
    }

    /** The face beside the step an edge between [a] and [b] lies on, where it is an end of the face across one of [steps]; null elsewhere. */
    private fun endAt(steps: List<Step>, a: FaceName, b: FaceName): FaceName? = listOf(a to b, b to a).firstOrNull { (between, side) ->
        steps.any { it.between == between } && steps.none { side == it.outer || side == it.inner }
    }?.second

    /**
     * What the rounds of [steps] made outright in [leant] leave in place of the edge between [a] and [b], where that is
     * the end of a step's face on a face beside the step: their ends there.
     */
    private fun profile(leant: Leant, steps: List<Step>, a: FaceName, b: FaceName): List<Edge> =
        endAt(steps, a, b)?.let { side -> leant.rounds.flatMap { Blends.edgesBetween(leant.body, it, side) } }.orEmpty()

    /** [leant] with the rounds of [pieces] made on its leant face, so that a round along its end follows theirs there. */
    private fun roundedFirst(leant: Leant, pieces: List<Step>, radii: Map<Edge, Double>, name: String): Leant {
        val on = leant.body
        val own = pieces.flatMap { listOf(it.convex, it.concave) }.flatMap { edge ->
            val now = leant.moved[edge]?.let(::listOf) ?: body.facesOn(edge).map(Face::name).let { (a, b) -> Blends.edgesBetween(on, a, b) }
            now.map { it to radii.getValue(edge) }
        }.toMap()
        val made = Blends.filletEach(on, own, name, tolerance).orFail()
        return Leant(made, emptyMap(), leant.names, newIn(made, on))
    }

    private fun newIn(made: Body, on: Body): Set<FaceName> =
        made.facesSince(on).mapNotNullTo(LinkedHashSet()) { it.name.takeIf { name -> on.faceCalled(name) == null } }

    /** The convex and the concave edge of each step where rounds of [radii] pass each other on its face. */
    fun passing(radii: Map<Edge, Double>): List<Pair<Edge, Edge>> = steps(radii).map { it.convex to it.concave }

    // Only a face with an edge asked for along either side of it can be a step's.
    private fun steps(radii: Map<Edge, Double>): List<Step> = radii.keys.flatMap { edge -> body.facesOn(edge).map { it to edge } }
        .groupBy({ it.first }, { it.second })
        .flatMap { (face, asked) ->
            val along = asked - ends(face, asked)
            if (along.size == 2) {
                listOfNotNull(along.let { (a, b) -> step(face, a, b, radii) ?: step(face, b, a, radii) })
            } else {
                pieces(face, along, radii)
            }
        }

    private fun convexOn(between: Face, edge: Edge): Boolean =
        body.facesOn(edge).singleOrNull { it !== between }?.let { isConvex(edge, between, it) } == true

    /** The convex edges of [asked] that are ends of the step across [between]: those a concave one of them runs to. */
    private fun ends(between: Face, asked: List<Edge>): Set<Edge> {
        val (convex, concave) = asked.partition { convexOn(between, it) }
        val met = concave.flatMap { listOf(it.startVertex, it.endVertex) }
        return convex.filter { edge -> met.any { it === edge.startVertex || it === edge.endVertex } }.toSet()
    }

    /**
     * The pieces of a step that runs on round corners, across [between]: each convex edge of [along] with the concave one
     * across from it, where every edge has its own and rounds pass each other on each piece; none otherwise.
     */
    private fun pieces(between: Face, along: List<Edge>, radii: Map<Edge, Double>): List<Step> {
        val (convex, concave) = along.partition { convexOn(between, it) }
        val paired = convex.mapNotNull { edge -> concave.minByOrNull { it.distanceTo(edge.midpoint) }?.let { edge to it } }
        val each = paired.size == concave.size && paired.map { it.second }.distinct().size == concave.size
        // Round a ring the rounds may pass each other along some pieces only: every piece is of the step all the same.
        val steps = if (each) paired.mapNotNull { (a, b) -> step(between, a, b, radii, ringed = true) } else emptyList()
        return steps.takeIf { found -> found.size == convex.size && found.any { it.passes } }.orEmpty()
    }

    /** The step whose convex edge is [convex] and concave edge [concave], either side of [between]; null where they are no such step. */
    private fun step(between: Face, convex: Edge, concave: Edge, radii: Map<Edge, Double>, ringed: Boolean = false): Step? {
        val (outer, between, inner) = sides(between, convex, concave) ?: return null
        val (round, fill) = radii.getValue(convex) to radii.getValue(concave)
        val across = { from: Vec3 -> across(from, convex, concave, listOf(outer, between, inner)) }
        val same = if (sameAllAlong(convex, concave, listOf(outer, between, inner))) across(convex.midpoint) ?: return null else null
        val holdOutside = convex in outsideFirst
        val lean = same?.let { lean(it, round, fill, holdOutside) }
        if (same != null && lean == null && !ringed) return null
        // Edges that meet at a corner are no step's two sides: their rounds are the corner's to join.
        val apart = setOf(convex.startVertex, convex.endVertex).intersect(setOf(concave.startVertex, concave.endVertex)).isEmpty()
        val sections = if (lean == null && apart) narrowest(convex, concave, between.surface).mapNotNull(across) else emptyList()
        // Rounds that only touch somewhere along a step whose width changes are laid as those that pass are.
        val passes = lean != null || sections.any { it.pass(round, fill, -tolerance.linear) }
        val rests = (sections + listOfNotNull(same)).any { if (holdOutside) it.reversed().rests(round) else it.rests(fill) }
        val sizes = ChangingStep.Sizes(round, fill, rests)
        return if (passes || ringed) Step(convex, concave, listOf(outer.name, between.name, inner.name), lean, sizes, passes) else null
    }

    /** The faces across a step from its [convex] edge to its [concave] one, [between] the middle one; null where the edges are not so. */
    private fun sides(between: Face, convex: Edge, concave: Edge): List<Face>? {
        val outer = body.facesOn(convex).singleOrNull { it !== between }
        val inner = body.facesOn(concave).singleOrNull { it !== between }
        val step = outer != null && inner != null && isConvex(convex, between, outer) && !isConvex(concave, between, inner)
        return if (step) listOfNotNull(outer, between, inner) else null
    }

    /**
     * The section of the step between [convex] and [concave], across its [faces], at [from] on the convex edge: the width
     * from there to the concave one, with the angle inside the solid at the convex edge and outside it at the concave
     * one; none where the way to the concave edge runs more along either edge than across it, as from an upright edge
     * to the foot edge it stands on.
     */
    private fun across(from: Vec3, convex: Edge, concave: Edge, faces: List<Face>): StepSection? {
        val at = concave.parameterOf(from)
        val to = concave.curve.point(at)
        val ways = listOf(convex.curve.derivative(convex.parameterOf(from)), concave.curve.derivative(at)).map { it.normalized() }
        return StepSection.across(from, to, faces[0], faces[1], faces[2]).takeIf { ways.all { way -> isAcross(to - from, way) } }
    }

    /** Whether [way], from one edge of a face to the other, runs more across an edge heading along [along] than along it. */
    private fun isAcross(way: Vec3, along: Vec3): Boolean = (way dot along).let { it * it * 2 } < (way dot way)

    /**
     * Points of [convex] where a step whose width changes may be narrowest: its ends and middle, its points nearest
     * [concave]'s ends and middle, and across from the centre of a circle [concave] runs on, where two circles in one
     * plane lie nearest and furthest: only where [convex] itself runs there, not the rest of the circle it is a part of.
     */
    private fun narrowest(convex: Edge, concave: Edge, across: Surface): List<Vec3> {
        val own = convex.stations(concave, across)
        val theirs = concave.stations(convex, across).map(concave.curve::point)
        val centres = listOfNotNull((concave.curve as? Circle)?.frame?.origin).flatMap { centre ->
            convex.curve.parameter(centre).let { listOf(it, it + PI) }.map(convex.curve::point)
        }.filter { convex.distanceTo(it) <= tolerance.linear }
        return (own + theirs.map(convex::parameterOf)).map(convex.curve::point) + centres
    }

    // The width opposite a line turns where the other edge stops moving across the line.
    private fun Edge.stations(other: Edge, across: Surface): List<Double> {
        val points = listOf(start, (start + end) / 2, end)
        val line = other.curve as? Line ?: return points
        if (across !is Plane || curve is Line) return points
        return points + curve.extremes(across.frame.z cross line.direction, start, end)
    }

    /**
     * [on] with the rounds of a step whose width changes along it, one that runs once round it or from one face
     * across it to another, made outright ([ChangingStep], [ChainStep]); along other steps whose width changes they are
     * not built yet.
     */
    private fun around(on: Body, pieces: List<Step>, name: String): Leant {
        val sides = pieces.map { step ->
            val (outer, between, inner) = listOf(step.outer, step.between, step.inner).map {
                on.faceCalled(it)
                    ?: refused(pieces, short = false)
            }
            ChangingStep.Sides(outer, between, inner)
        }
        // A ball too large for the faces it rolls on loses its way on them, however that is found.
        val made = outcomeOf {
            if (pieces.size == 1) {
                val step = pieces.single()
                ChangingStep(on, sides.single(), step.sizes, name, tolerance) { refused(pieces, short = true) }
                    .made(step.convex in outsideFirst)
            } else {
                chain(on, pieces, sides, name)
            }
        }
        if (made !is Outcome.Done) refused(pieces, short = true)
        val round = made.value ?: refused(pieces, short = false)
        return Leant(round, emptyMap(), rounds = newIn(round, on))
    }

    /** [on] with the rounds of the ring of [pieces], each with its [sides], made outright ([ChainStep]); null where they are not built yet. */
    private fun chain(on: Body, pieces: List<Step>, sides: List<ChangingStep.Sides>, name: String): Body? {
        val sizes = pieces.first().sizes
        val one = pieces.all {
            abs(it.sizes.round - sizes.round) <= tolerance.linear && abs(it.sizes.fill - sizes.fill) <= tolerance.linear
        }
        val parts = sides.map { side ->
            val edges = listOf(side.outer, side.inner).map { Blends.edgesBetween(on, it.name, side.between.name).singleOrNull() }
            val (outer, inner) = edges
            if (outer == null || inner == null) return null
            ChainStep.Piece(outer, side.outer, inner, side.inner)
        }
        val short = { refused(pieces, short = true) }
        // Straight sides round sharp corners, each with its own width and radii.
        val sharp = parts.zip(pieces).map { (part, step) ->
            SharpStep.Piece(part.rim, part.outer, part.root, part.inner, step.sizes.round, step.sizes.fill, step.convex in outsideFirst)
        }
        val all = ChangingStep.Sizes(sizes.round, sizes.fill, pieces.any { it.sizes.rests })
        val between = sides.first().between
        val held = pieces.map { it.convex in outsideFirst }.distinct().singleOrNull()
        return SharpStep(on, between, sharp, SharpStep.How(name, tolerance, short)).made()
            ?: held?.takeIf { one }?.let { ChainStep(on, between, parts, ChainStep.How(all, name, tolerance, short)).made(it) }
    }

    /** Refuses the rounds of [pieces]: the faces beside the step too [short] for them, or else its changing width not built yet. */
    private fun refused(pieces: List<Step>, short: Boolean): Nothing = fail(
        if (short) FailureKind.INVALID_INPUT else FailureKind.UNSUPPORTED_GEOMETRY,
        if (short) {
            "the faces beside ${pieces.first().between} are too short for rounds that run into each other across it"
        } else {
            "rounds that run into each other across ${pieces.first().between}, whose width changes along it, are not built yet"
        },
        pieces.flatMap { listOf(it.convex.midpoint, it.concave.midpoint) },
        pieces.flatMap { listOf(it.outer, it.between, it.inner) }.distinct(),
        remedy = "use a smaller radius",
    )

    /** Whether rounds of [round] and [fill] on the edges of a step of [section] have no room side by side on its face. */
    private fun pass(section: StepSection, round: Double, fill: Double): Boolean = section.pass(round, fill, tolerance.linear)

    /**
     * How the face of a step of [section] leans for rounds of [round] and [fill] on its convex and concave edges: to
     * the tangent they share where they touch ([StepSection]). Null where the rounds lie side by side on the face as it
     * is, or do not come together.
     */
    private fun lean(section: StepSection, round: Double, fill: Double, holdOutside: Boolean): Lean? =
        section.takeIf { pass(it, round, fill) }?.tangent(round, fill, holdOutside)?.takeIf { it.least > tolerance.linear }
            ?.let { Lean(it.fromConvex, it.fromConcave, it.alongOuter, it.alongInner) }

    private fun lean(on: Body, pieces: List<Step>, lean: Lean, name: String): Leant? {
        val step = pieces.first()
        return when {
            pieces.size > 1 -> ring(on, pieces, lean, name)
            step.convex.isClosed && step.convex.curve is Circle -> turned(on, step, lean)?.let { Leant(it, emptyMap()) }
            else -> cut(on, step, lean, name)?.let { Leant(it, emptyMap()) }
        }
    }

    /** [on] with the ring of [pieces], a step that runs on round corners, leant piece by piece ([LeantRing]). */
    private fun ring(on: Body, pieces: List<Step>, lean: Lean, name: String): Leant? {
        val parts = pieces.mapNotNull { piece ->
            val faces = listOfNotNull(on.faceCalled(piece.outer), on.faceCalled(piece.inner))
            val edges = listOf(piece.outer to piece.between, piece.between to piece.inner).mapNotNull { (a, b) ->
                Blends.edgesBetween(on, a, b).singleOrNull()
            }
            if (faces.size == 2 && edges.size == 2) LeantRing.Piece(faces[0], edges[0], faces[1], edges[1]) else null
        }
        val made = on.faceCalled(pieces.first().between)?.takeIf { parts.size == pieces.size }
            ?.let { LeantRing(on, tolerance).leant(it, parts, lean.alongOuter, lean.alongInner) }
        // A round is named after the two faces of its edge, in order.
        val called = { a: FaceName, b: FaceName -> listOf(a.value, b.value).sorted().joinToString("|", "$name[", "]") }
        val names = pieces.flatMap { piece ->
            val part = LeantRing.Made.named(piece.between, piece.outer)
            listOf(
                called(piece.outer, part) to called(piece.outer, piece.between),
                called(part, piece.inner) to called(piece.between, piece.inner),
            )
        }.toMap()
        return made?.let { ring ->
            val moved = pieces.zip(ring.rims).flatMap { (piece, rims) -> listOf(piece.convex to rims.first, piece.concave to rims.second) }
            Leant(ring.body, moved.toMap(), names)
        }
    }

    /** [on] with a straight [step]'s face leant: cut back from the convex edge and filled in from the concave one, to one face under its name. */
    private fun cut(on: Body, step: Step, lean: Lean, name: String): Body? {
        val along = setOf(step.between)
        val convex = Blends.edgesBetween(on, step.outer, step.between)
        val cut = Blends.chamfer(on, convex, lean.fromConvex, name, tolerance, second = lean.alongOuter, along = along)
        val filled = (cut as? Outcome.Done)?.value?.let { made ->
            Blends.chamfer(
                made,
                Blends.edgesBetween(made, step.between, step.inner),
                lean.fromConcave,
                name,
                tolerance,
                second = lean.alongInner,
                along = along,
            )
        }
        val made = (filled as? Outcome.Done)?.value?.takeIf { it.facesCalled(step.between).isEmpty() }
        // The two cuts come out as one face, which stands for the face between.
        val leant = made?.facesSince(on)?.singleOrNull { on.facesCalled(it.name).isEmpty() } ?: return null
        return made.replacingFaces(mapOf(leant to listOf(Face(leant.surface, leant.forward, leant.loops, step.between, leant.origins))))
    }

    /**
     * [on] with [step]'s face, turned about its edges' axis, leant: the cone, plane or cylinder through the circle on the
     * face beyond each edge that the leant face reaches back to, in place of the face between, and the faces beyond ending
     * on those circles. Made as the surfaces themselves: a cut along a rim that is not square is drawn as a spline.
     */
    private fun turned(on: Body, step: Step, lean: Lean): Body? {
        val sides = listOf(step.outer to step.between, step.between to step.inner).mapNotNull { (a, b) ->
            Blends.edgesBetween(on, a, b).singleOrNull()
        }
        val faces = listOf(step.outer, step.between, step.inner).mapNotNull(on::faceCalled)
        // A ring between its two edges and nothing else: any other loop of it would lie on the face no longer.
        val ring = faces.size > sides.size && faces[1].loops.map { it.coedges.singleOrNull()?.edge }.toSet() == sides.toSet()
        if (sides.size != 2 || !ring) return null
        val rims = listOfNotNull(rimBack(on, sides[0], faces[0], lean.alongOuter), rimBack(on, sides[1], faces[2], lean.alongInner))
        return rims.takeIf { it.size == sides.size }?.let { leant(on, faces, sides.zip(it).toMap()) }
    }

    /** [on] with the step's three [faces] ending on the [moved] rims, the middle one the surface straight between them. */
    private fun leant(on: Body, faces: List<Face>, moved: Map<Edge, Edge>): Body {
        val (outer, between, inner) = faces
        val (low, high) = moved.values.toList()
        val leant = straightBetween(low.curve as Circle, high.curve as Circle, tolerance)
        val middle = (low.midpoint + high.midpoint) / 2.0
        val forward = (leant.normal(leant.parameters(middle)) dot between.normalAt(moved.keys.first().midpoint)) > 0.0
        val ending = { face: Face ->
            face.loops.map { loop -> Loop(loop.coedges.map { use -> use.copy(edge = moved[use.edge] ?: use.edge) }) }
        }
        val made = mapOf(
            outer to Face(outer.surface, outer.forward, ending(outer), outer.name, outer.origins),
            inner to Face(inner.surface, inner.forward, ending(inner), inner.name, inner.origins),
            between to Face(leant, forward, ending(between), between.name, between.origins),
        )
        return on.replacingFaces(made.mapValues { listOf(it.value) })
    }

    /** The circle about [edge]'s axis on [face] [far] back from it across the face, as a closed edge running as [edge] does. */
    private fun rimBack(on: Body, edge: Edge, face: Face, far: Double): Edge? {
        val circle = edge.curve as? Circle ?: return null
        val use = on.usesOf[edge].orEmpty().singleOrNull { it.first === face }?.second ?: return null
        val at = edge.midpoint
        val along = edge.curve.derivative((edge.start + edge.end) / 2).normalized().let { if (use.forward) it else -it }
        val back = at + (face.normalAt(at) cross along) * far - circle.frame.origin
        val height = back dot circle.frame.z
        val rim = Circle(circle.frame.copy(origin = circle.frame.origin + circle.frame.z * height), (back - circle.frame.z * height).length)
        return Vertex(rim.point(edge.start)).let { Edge(rim, edge.start, edge.end, it, it) }
    }

    private fun isConvex(edge: Edge, face: Face, other: Face): Boolean {
        val use = body.usesOf[edge].orEmpty().singleOrNull { it.first === face }?.second ?: return false
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val outward = (if (use.forward) tangent else -tangent) cross face.normalAt(edge.midpoint)
        return (outward dot other.normalAt(edge.midpoint)) > tangent.length * tolerance.angular
    }

    /** Whether the section across [convex] and [concave] through [faces] is the same all along them, and made of straight lines. */
    private fun sameAllAlong(convex: Edge, concave: Edge, faces: List<Face>): Boolean {
        val (a, b) = convex.curve to concave.curve
        return when {
            a is Line && b is Line -> (a.direction cross b.direction).length <= tolerance.angular && faces.all { it.surface is Plane }
            a is Circle && b is Circle -> {
                val axis = a.frame.z
                (axis cross b.frame.z).length <= tolerance.angular && onAxis(b.frame.origin, a.frame.origin, axis) &&
                    faces.all { turnedAbout(it.surface, a.frame.origin, axis) }
            }
            else -> false
        }
    }

    private fun onAxis(p: Vec3, origin: Vec3, axis: Vec3): Boolean = ((p - origin) cross axis).length <= tolerance.linear

    /** Whether [surface] is turned about the axis through [origin] along [axis] with a straight line for its section. */
    private fun turnedAbout(surface: Surface, origin: Vec3, axis: Vec3): Boolean = when (surface) {
        is Plane -> (surface.frame.z cross axis).length <= tolerance.angular
        is Cylinder -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin, origin, axis)
        is Cone -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin, origin, axis)
        else -> false
    }
}
