package dittocad.model.evaluation

import dittocad.code.Axis
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.Plane
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.evaluate
import dittocad.code.parts
import dittocad.code.readNames
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.numbers.Message
import kotlin.math.abs
import dittocad.kernel.construct.Profile as KernelProfile

/** One instruction in one scope, with the values of the names it reads: everything that decides its solid. */
private data class InstructionKey(val scope: String, val solid: Solid, val values: Map<String, Quantity?>)

/** Why an instruction made no solid, [said]: a value it could not evaluate, or the kernel's failure. */
internal class InstructionFailure(val said: Message, val failure: Failure? = null) : RuntimeException(said.toString()) {
    constructor(reason: String) : this(Message.of(reason))
}

/**
 * Builds instructions into the kernel's bodies, caching every instruction's solid by the instruction and the values of
 * the names it reads, so an edit rebuilds only the instructions it changes and those made from them. Holds what the
 * last two evaluations used, so undoing an edit is free and a long session stays bounded.
 */
internal class InstructionCache(private val tolerance: Tolerance) {
    private val built = HashMap<InstructionKey, Body>()
    private var usedThisRun = HashSet<InstructionKey>()
    private var usedLastRun = emptySet<InstructionKey>()

    /** Instructions built rather than taken from the cache, over this cache's lifetime. */
    var builds = 0
        private set

    /** The solid [solid] makes, its faces named under [scope], reading names from [values]. */
    fun build(scope: String, solid: Solid, values: (String) -> Quantity?): Body {
        val key = InstructionKey(scope, solid, solid.readNames().associateWith(values))
        usedThisRun += key
        return built[key] ?: make(scope, solid, values).also {
            builds++
            built[key] = it
        }
    }

    /** Ends an evaluation that stopped early: keeps what it and the last finished one used, and drops the rest. */
    fun stopRun() {
        built.keys.retainAll(usedThisRun + usedLastRun)
        usedThisRun = HashSet()
    }

    /** Ends an evaluation: keeps what this one and the one before used, and drops the rest. */
    fun endRun() {
        built.keys.retainAll(usedThisRun + usedLastRun)
        usedLastRun = usedThisRun
        usedThisRun = HashSet()
    }

    private fun make(scope: String, solid: Solid, values: (String) -> Quantity?): Body {
        fun part(of: Solid) = build(scope, of, values)
        fun length(expression: Expression, what: String) = measure(expression, Dimension.LENGTH, what, values)
        return when (solid) {
            is Solid.Extrusion -> extrusion(scope, solid, ::length)
            is Solid.Revolution -> revolution(scope, solid, ::length) { measure(it, Dimension.ANGLE, "angle", values) }
            is Solid.Moved -> part(solid.solid).transformed(
                Transform.translation(Vec3(length(solid.offset.x, "x"), length(solid.offset.y, "y"), length(solid.offset.z, "z"))),
            )
            is Solid.Rotated -> part(solid.solid).transformed(
                Transform.rotation(axisOf(solid.axis), measure(solid.angle, Dimension.ANGLE, "angle", values)),
            )
            is Solid.Pattern -> pattern(scope, solid, part(solid.solid), values)
            is Solid.Mirrored -> part(solid.solid).transformed(reflectionIn(solid.plane, length(solid.offset, "offset")))
                .renamed { named(scope, solid.name, it) }
            is Solid.CutByPlane -> cutByPlane(scope, solid, part(solid.solid), length(solid.offset, "offset"))
            is Solid.Blended -> blended(scope, solid, part(solid.solid), length(solid.size, solid.rounding.sizeWord))
            is Solid.Shelled -> shelled(scope, solid, part(solid.solid), length(solid.thickness, "thickness"))
            is Solid.Drafted -> drafted(scope, solid, part(solid.solid), measure(solid.angle, Dimension.ANGLE, "angle", values))
            is Solid.Union -> solid.parts.map(::part).reduce { a, b -> kernel("add", Booleans.union(a, b, tolerance)) }
            is Solid.Subtraction -> solid.parts.map(::part).reduce { a, b -> kernel("cut", Booleans.subtract(a, b, tolerance)) }
            is Solid.Intersection -> solid.parts.map(::part).reduce { a, b -> kernel("intersect", Booleans.intersect(a, b, tolerance)) }
        }
    }

    private fun extrusion(scope: String, solid: Solid.Extrusion, length: (Expression, String) -> Double): Body {
        val profile = when (val shape = solid.profile) {
            is Profile.Rectangle -> KernelProfile.rectangle(length(shape.width, "width"), length(shape.height, "height"))
            is Profile.Circle -> KernelProfile.circle(length(shape.radius, "radius"))
        }
        val origin = Vec3(length(solid.origin.x, "x"), length(solid.origin.y, "y"), length(solid.origin.z, "z"))
        val distance = length(solid.distance, "distance")
        val frame = when (solid.plane) {
            Plane.XY -> Frame(origin, Vec3.X, Vec3.Y)
            Plane.XZ -> Frame(origin, Vec3.X, Vec3.Z)
            Plane.YZ -> Frame(origin, Vec3.Y, Vec3.Z)
        }
        // A negative distance sweeps the profile, where it is drawn, the other way along the normal.
        val start = if (distance >= 0.0) frame else frame.copy(origin = frame.origin + frame.z * distance)
        return kernel(null, Solids.extrude(profile, start, abs(distance), scope + solid.name, tolerance))
    }

    /** [solid]'s profile, drawn on the XY plane at its offset, turned about the Y axis. */
    private fun revolution(
        scope: String,
        solid: Solid.Revolution,
        length: (Expression, String) -> Double,
        angle: (Expression) -> Double,
    ): Body {
        val at = Vec2(length(solid.x, "x"), length(solid.y, "y"))
        val profile = when (val shape = solid.profile) {
            is Profile.Rectangle -> KernelProfile.rectangle(length(shape.width, "width"), length(shape.height, "height"), corner = at)
            is Profile.Circle -> KernelProfile.circle(length(shape.radius, "radius"), centre = at)
        }
        val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return kernel(null, Solids.revolve(profile, Frame.WORLD, yAxis, angle(solid.angle), scope + solid.name, tolerance))
    }

    /**
     * [source] and its copies by [solid]'s steps, added into one volume in pairs: each copy's faces named after the
     * pattern, its place from 2 on, then the source's own names.
     */
    private fun pattern(scope: String, solid: Solid.Pattern, source: Body, values: (String) -> Quantity?): Body {
        val count = measure(solid.count, Dimension.NONE, "count", values)
        if (!Repeats.isCount(count)) {
            throw InstructionFailure("count '${solid.count.toMaths()}' is not a whole number from 2 to ${Repeats.MAX_COPIES}")
        }
        fun length(expression: Expression, what: String) = measure(expression, Dimension.LENGTH, what, values)
        val steps = when (val step = solid.step) {
            is Solid.Pattern.Step.Along -> Repeats.along(axisOf(step.axis), length(step.spacing, "spacing"), count.toInt())
            is Solid.Pattern.Step.Around -> {
                val (x, y, z) = step.origin.coordinates.zip(listOf("x", "y", "z")) { expression, what -> length(expression, what) }
                val turn = measure(step.angle, Dimension.ANGLE, "angle", values)
                Repeats.around(axisOf(step.axis), Vec3(x, y, z), turn, count.toInt(), tolerance.angular)
            }
        }
        val copies = steps.mapIndexed { index, motion ->
            source.transformed(motion).renamed { named(scope, "${solid.name}.${index + 2}", it) }
        }
        return Repeats.added(listOf(source) + copies) { a, b -> kernel("add", Booleans.union(a, b, tolerance)) }
    }

    /** [body] less what lies beyond [solid]'s plane, [offset] along its axis: a box past it there, cut away. */
    private fun cutByPlane(scope: String, solid: Solid.CutByPlane, body: Body, offset: Double): Body {
        val axis = normalOf(solid.plane)
        val tool =
            kernel(null, HalfSpace.beyond(axis * offset, if (solid.flipped) -axis else axis, listOf(body), scope + solid.name, tolerance))
        val kept = kernel("cut", Booleans.subtract(body, tool, tolerance))
        if (kept.isEmpty) throw InstructionFailure("the cut by ${if (solid.flipped) "-" else ""}${solid.plane} leaves nothing of the solid")
        return kept
    }

    /** Rounds or bevels the edges round the faces [solid] picks on [body], or every edge where it picks none. */
    private fun blended(scope: String, solid: Solid.Blended, body: Body, size: Double): Body {
        val edges = if (solid.faces.isEmpty()) {
            body.edges
        } else {
            picked(scope, body, solid.faces, solid.rounding.word).flatMap { it.edges }.distinct()
        }
        return kernel(
            null,
            when (solid.rounding) {
                Solid.Blended.Rounding.FILLET -> Blends.fillet(body, edges, size, scope + solid.name, tolerance)
                Solid.Blended.Rounding.CHAMFER -> Blends.chamfer(body, edges, size, scope + solid.name, tolerance)
            },
        )
    }

    /** Hollows [body] to walls of [thickness], open at the faces [solid] picks, or closed all round. */
    private fun shelled(scope: String, solid: Solid.Shelled, body: Body, thickness: Double): Body {
        val open = picked(scope, body, solid.open, "open").map { it.name }.toSet()
        return kernel(null, Shells.shell(body, thickness, open, scope + solid.name, tolerance))
    }

    /** Tilts the faces [solid] picks on [body] about the XY plane through the script's origin. */
    private fun drafted(scope: String, solid: Solid.Drafted, body: Body, angle: Double): Body {
        val faces = picked(scope, body, solid.faces, "draft").map { it.name }.toSet()
        return kernel(null, Shells.draft(body, faces, angle, Frame.WORLD, tolerance))
    }

    /** The faces of [body] that [picks] name, each pick the tail of a face's name within [scope]; one naming none fails. */
    private fun picked(scope: String, body: Body, picks: List<String>, what: String): List<Face> = picks.flatMap { pick ->
        body.faces.filter { face ->
            val name = face.name.value.removePrefix(scope)
            name == pick || name.endsWith(".$pick")
        }.ifEmpty { throw InstructionFailure("no face of the solid is named '$pick' to $what") }
    }.distinct()

    private fun kernel(operation: String?, outcome: Outcome<Body>): Body = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw InstructionFailure(
            operation?.let { Message.of("$it failed: ") + outcome.failure.said } ?: outcome.failure.said,
            outcome.failure,
        )
    }

    private companion object {
        /** [face] renamed under [name] in [scope]: `F1/` and `a.pattern1.2` make `F1/a.box0.top` into `F1/a.pattern1.2.a.box0.top`. */
        fun named(scope: String, name: String, face: FaceName) = FaceName("$scope$name.${face.value.removePrefix(scope)}")

        /** The reflection in the plane parallel to [plane] that lies [offset] along its normal from the origin. */
        fun reflectionIn(plane: Plane, offset: Double): Transform = normalOf(plane).let { Transform.reflection(it * offset, it) }

        /** The axis a principal plane is named without: Z for XY, Y for XZ, X for YZ. */
        fun normalOf(plane: Plane): Vec3 = when (plane) {
            Plane.XY -> Vec3.Z
            Plane.XZ -> Vec3.Y
            Plane.YZ -> Vec3.X
        }

        fun axisOf(axis: Axis) = when (axis) {
            Axis.X -> Vec3.X
            Axis.Y -> Vec3.Y
            Axis.Z -> Vec3.Z
        }

        fun measure(expression: Expression, dimension: Dimension, what: String, values: (String) -> Quantity?): Double =
            when (val evaluated = expression.evaluate(values)) {
                is Evaluated.Failed -> throw InstructionFailure("$what '${expression.toMaths()}': ${evaluated.reason}")
                is Evaluated.Value -> evaluated.quantity.takeIf { it.dimension == dimension }?.value
                    ?: throw InstructionFailure("$what '${expression.toMaths()}' is ${evaluated.quantity.dimension}, not $dimension")
            }
    }
}
