package dittocad.model.evaluation

import dittocad.code.Axis
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.Plane
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.evaluate
import dittocad.code.outlinesRead
import dittocad.code.parts
import dittocad.code.pathsRead
import dittocad.code.readNames
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BevelPair
import dittocad.kernel.construct.GearForm
import dittocad.kernel.construct.GearSpan
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.construct.WormTeeth
import dittocad.kernel.construct.Worms
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.TWO_PI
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
import kotlin.math.min
import dittocad.kernel.construct.Profile as KernelProfile

/**
 * One instruction in one scope, with the values of the names it reads and the regions of the sketches it extrudes:
 * everything that decides its solid.
 */
private data class InstructionKey(
    val scope: String,
    val solid: Solid,
    val values: Map<String, Quantity?>,
    val sketches: Map<String, SketchShape> = emptyMap(),
    val paths: Map<Solid.Pattern.Step.Path, SweepPath>,
)

/**
 * The regions a sketch bound to a script's sketch input bounds, each with its name, drawn in [frame], as it was solved,
 * and its [lines] by id, each from its start to its end; or the region of a face bound to a face input, in its pieces.
 */
internal data class SketchShape(val frame: Frame, val regions: List<SketchRegion>, val lines: Map<String, Pair<Vec2, Vec2>> = emptyMap())

/** What finds the sketch bound to a sketch input where there is none: a failure saying so. */
internal val NO_SKETCHES: (String) -> SketchShape = { throw InstructionFailure("no sketch is picked for '$it'") }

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
    private val built = LinkedHashMap<InstructionKey, Body>()
    private var usedThisRun = LinkedHashSet<InstructionKey>()
    private var usedLastRun = emptySet<InstructionKey>()
    private var usedBeforeLast = emptySet<InstructionKey>()

    /** Instructions built rather than taken from the cache, over this cache's lifetime. */
    var builds = 0
        private set

    /**
     * The solid [solid] makes, its faces named under [scope], reading names from [values] and the sketches its sketch
     * inputs are bound to from [sketches].
     */
    fun build(
        scope: String,
        solid: Solid,
        values: (String) -> Quantity?,
        sketches: (String) -> SketchShape = NO_SKETCHES,
        paths: Map<Solid.Pattern.Step.Path, SweepPath> = emptyMap(),
    ): Body {
        val read = if (paths.isEmpty()) emptyMap() else solid.pathsRead().associateWith(paths::getValue)
        val key = InstructionKey(scope, solid, solid.readNames().associateWith(values), solid.outlinesRead().associateWith(sketches), read)
        usedThisRun += key
        return built[key] ?: make(key, values, sketches).also {
            builds++
            built[key] = it
        }
    }

    /** Forget only the additions made before a refit, whether the preview finished or was superseded. */
    fun discardPreview() {
        if (usedThisRun.isEmpty()) return
        usedThisRun.forEach { if (it !in usedLastRun && it !in usedBeforeLast) built.remove(it) }
        usedThisRun = LinkedHashSet()
    }

    /** Ends an evaluation that stopped early: keeps what it and the last finished one used, and drops the rest. */
    fun stopRun(provisional: Boolean = false) {
        if (provisional) return discardPreview()
        built.keys.retainAll(usedThisRun + usedLastRun)
        usedBeforeLast = emptySet()
        usedThisRun = LinkedHashSet()
    }

    /** Ends an evaluation: keeps what this one and the one before used, and drops the rest. */
    fun endRun() {
        built.keys.retainAll(usedThisRun + usedLastRun)
        usedBeforeLast = usedLastRun
        usedLastRun = usedThisRun
        usedThisRun = LinkedHashSet()
    }

    private fun make(key: InstructionKey, values: (String) -> Quantity?, sketches: (String) -> SketchShape): Body {
        val (scope, solid) = key
        fun part(of: Solid) = build(scope, of, values, sketches, key.paths)
        fun length(expression: Expression, what: String) = measure(expression, Dimension.LENGTH, what, values)
        return when (solid) {
            is Solid.Extrusion -> when (val profile = solid.profile) {
                is Profile.Sketched -> sketched(scope, solid, profile, sketches(profile.input), ::length)
                is Profile.Faced -> faced(scope, solid, sketches(profile.input), length(solid.distance, "distance"))
                else -> extrusion(scope, solid, ::length, values)
            }
            is Solid.Revolution -> (solid.profile as? Profile.Sketched)?.let {
                sketchRevolved(scope, solid, it, sketches(it.input), measure(solid.angle, Dimension.ANGLE, "angle", values))
            } ?: revolution(scope, solid, ::length, values) { measure(it, Dimension.ANGLE, "angle", values) }
            is Solid.Sphere -> sphere(scope, solid, ::length)
            is Solid.Gear -> gear(scope, solid, ::length) { expression, dimension, what -> measure(expression, dimension, what, values) }
            is Solid.Moved -> part(solid.solid).transformed(
                Transform.translation(Vec3(length(solid.offset.x, "x"), length(solid.offset.y, "y"), length(solid.offset.z, "z"))),
            )
            is Solid.Rotated -> part(solid.solid).transformed(
                Transform.rotation(axisOf(solid.axis), measure(solid.angle, Dimension.ANGLE, "angle", values)),
            )
            is Solid.Pattern -> pattern(scope, solid, part(solid.solid), values, key.paths)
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

    private fun extrusion(
        scope: String,
        solid: Solid.Extrusion,
        length: (Expression, String) -> Double,
        values: (String) -> Quantity?,
    ): Body {
        val profile = drawn(solid.profile, Vec2(0.0, 0.0), length, values)
            ?: error("a sketch's or a face's regions are swept where they lie")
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

    /** A ball turned from a half disc about the upright through its centre: one whole face of its sphere, with no edge. */
    private fun sphere(scope: String, solid: Solid.Sphere, length: (Expression, String) -> Double): Body {
        val radius = length(solid.radius, "radius")
        if (radius <= tolerance.linear) throw InstructionFailure("the radius '${solid.radius.toMaths()}' makes no ball")
        val centre = Vec3(length(solid.centre.x, "x"), length(solid.centre.y, "y"), length(solid.centre.z, "z"))
        val half = KernelProfile(
            ProfileLoop.Path(
                Vec2(0.0, -radius),
                listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(0.0, -radius))),
            ),
        )
        val frame = Frame(centre, Vec3.X, Vec3.Z)
        return kernel(null, Solids.revolve(half, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, scope + solid.name, tolerance))
    }

    private fun worm(
        name: String,
        solid: Solid.Gear,
        thread: Solid.Gear.Worm,
        length: (Expression, String) -> Double,
        measure: (Expression, Dimension, String) -> Double,
    ): Body {
        fun count(expression: Expression, what: String): Int = measure(expression, Dimension.NONE, what)
            .takeIf { it == kotlin.math.floor(it) && it in 1.0..Int.MAX_VALUE.toDouble() }
            ?.toInt() ?: throw InstructionFailure("use a positive whole number of $what for '${expression.toMaths()}'")
        val teeth = WormTeeth(
            count(thread.mateStarts ?: solid.teeth, "starts"),
            length(thread.lead, "lead"),
            length(thread.pitchRadius, "pitch radius"),
            measure(solid.pressureAngle, Dimension.ANGLE, "pressure angle"),
            length(solid.backlash, "backlash"),
        )
        val body = if (thread.mateStarts == null) {
            Worms.worm(teeth, length(solid.width, "length"), name, tolerance)
        } else {
            Worms.wheel(teeth, count(solid.teeth, "teeth"), length(solid.width, "width"), name, tolerance)
        }
        return kernel(null, body)
    }

    /**
     * An involute gear or rack as [solid] says, on the XY plane and up its width along Z, its teeth leaning at its helix
     * ([Gears.solid]).
     */
    private fun gear(
        scope: String,
        solid: Solid.Gear,
        length: (Expression, String) -> Double,
        measure: (Expression, Dimension, String) -> Double,
    ): Body {
        solid.worm?.let { return worm(scope + solid.name, solid, it, length, measure) }
        val teeth = GearTeeth(
            length(solid.module, "module"),
            wholeTeeth(solid.teeth, measure(solid.teeth, Dimension.NONE, "teeth")),
            measure(solid.pressureAngle, Dimension.ANGLE, "pressure angle"),
            measure(solid.shift, Dimension.NONE, "shift"),
            length(solid.backlash, "backlash"),
        )
        val size = length(solid.size, "size")
        val width = length(solid.width, "width")
        solid.bevel?.let { bevel ->
            val mate = wholeTeeth(bevel.mateTeeth, measure(bevel.mateTeeth, Dimension.NONE, "mate teeth"))
            val angle = measure(bevel.shaftAngle, Dimension.ANGLE, "shaft angle")
            return kernel(null, Gears.bevel(BevelPair(teeth, mate, angle), width, size, scope + solid.name, tolerance))
        }
        val form = when (solid.kind) {
            Solid.Gear.GearKind.EXTERNAL -> GearForm.External(size)
            Solid.Gear.GearKind.INTERNAL -> GearForm.Internal(size)
            Solid.Gear.GearKind.RACK -> GearForm.Rack(size)
        }
        val span = GearSpan(width, measure(solid.helix, Dimension.ANGLE, "helix"), solid.herringbone)
        return kernel(null, Gears.solid(teeth, form, span, scope + solid.name, tolerance))
    }

    private fun wholeTeeth(teeth: Expression, count: Double): Int =
        count.takeIf { it == kotlin.math.floor(it) && it <= Int.MAX_VALUE }?.toInt()
            ?: throw InstructionFailure("a gear has a whole number of teeth, not '${teeth.toMaths()}'")

    /**
     * The regions of [sketch] that [profile] picks, or all, swept [solid]'s distance along the sketch's normal, one solid
     * of them all: faces named after [solid], or where there are several regions after each one's place among them, as
     * a visual extrusion of the same regions names its own.
     */
    private fun sketched(
        scope: String,
        solid: Solid.Extrusion,
        profile: Profile.Sketched,
        sketch: SketchShape,
        length: (Expression, String) -> Double,
    ): Body {
        val distance = length(solid.distance, "distance")
        // A negative distance sweeps the regions, where they are drawn, the other way along the normal.
        val frame = sketch.frame.let { if (distance >= 0.0) it else it.copy(origin = it.origin + it.z * distance) }
        return united(scope + solid.name, picked(profile, sketch)) { region, named ->
            Solids.extrude(region, frame, abs(distance), named, tolerance)
        }
    }

    /**
     * The regions of [sketch] that [profile] picks, or all, turned [angle] about the sketch's own axis that [solid] names,
     * through its origin: a full turn at most, as a visual revolve of the same regions turns and names them.
     */
    private fun sketchRevolved(
        scope: String,
        solid: Solid.Revolution,
        profile: Profile.Sketched,
        sketch: SketchShape,
        angle: Double,
    ): Body {
        if (angle <= 0.0 || angle > Repeats.FULL_TURN + tolerance.angular) {
            throw InstructionFailure("the angle '${solid.angle.toMaths()}' turns it ${if (angle <= 0.0) "no way" else "past a full turn"}")
        }
        val axis = solid.line?.let { line ->
            val (start, end) = sketch.lines[line]?.takeIf { (start, end) -> (end - start).length > tolerance.linear }
                ?: throw InstructionFailure("the sketch bound to '${profile.input}' has no line '$line' to turn about")
            Axis2(start, end - start)
        } ?: Axis2(Vec2(0.0, 0.0), if (solid.axis == Axis.X) Vec2(1.0, 0.0) else Vec2(0.0, 1.0))
        val turn = min(angle, Repeats.FULL_TURN)
        val regions = picked(profile, sketch)
        return united(scope + solid.name, regions, onOneSide(regions, axis)) { region, named ->
            Solids.revolve(region, sketch.frame, axis, turn, named, tolerance)
        }
    }

    /**
     * Every piece of the face [face] outlines swept [distance] along its outward normal, one solid of them all, each
     * piece's faces named after [solid], as a visual extrusion from the same face names its own.
     */
    private fun faced(scope: String, solid: Solid.Extrusion, face: SketchShape, distance: Double): Body {
        val frame = face.frame.let { if (distance >= 0.0) it else it.copy(origin = it.origin + it.z * distance) }
        return face.regions.map { kernel(null, Solids.extrude(it.profile, frame, abs(distance), scope + solid.name, tolerance)) }
            .reduce { sum, next -> kernel("add", Booleans.union(sum, next, tolerance)) }
    }

    /** The regions of [sketch] that [profile] names, or those it fills; failing where it names none that are there. */
    private fun picked(profile: Profile.Sketched, sketch: SketchShape): List<KernelProfile> {
        val picked = profile.regions
        return sketch.regions.swept(picked).map { it.profile }.ifEmpty {
            throw InstructionFailure(
                "none of the regions ${picked?.joinToString().orEmpty()} of the sketch bound to '${profile.input}' is there",
            )
        }
    }

    /**
     * One solid of [regions], each made by [made] with its faces named after [name], or after its place among several:
     * regions of one sketch swept alike, which share no volume where they are [apart], with no Boolean where they share whole walls.
     */
    private fun united(
        name: String,
        regions: List<KernelProfile>,
        apart: Boolean = true,
        made: (KernelProfile, String) -> Outcome<Body>,
    ): Body = regions.mapIndexed { index, region -> kernel(null, made(region, if (regions.size == 1) name else "$name.r$index")) }
        .let { solids -> unitedApart(solids, tolerance, apart) { sum, next -> kernel("add", Booleans.union(sum, next, tolerance)) } }

    /**
     * The outline [shape] draws at [at]: a rectangle's corner, a circle's or a polygon's centre there; null for a sketch's
     * or a face's regions, which are drawn where they lie.
     */
    private fun drawn(shape: Profile, at: Vec2, length: (Expression, String) -> Double, values: (String) -> Quantity?): KernelProfile? =
        when (shape) {
            is Profile.Rectangle -> KernelProfile.rectangle(length(shape.width, "width"), length(shape.height, "height"), corner = at)
            is Profile.Circle -> KernelProfile.circle(length(shape.radius, "radius"), centre = at)
            is Profile.Polygon -> KernelProfile.regularPolygon(
                length(shape.radius, "radius"),
                wholeSides(shape.sides, measure(shape.sides, Dimension.NONE, "sides", values)),
                measure(shape.angle, Dimension.ANGLE, "angle", values),
                centre = at,
                walls = shape.walls.map { length(it, "wall") },
            )
            is Profile.Sketched, is Profile.Faced -> null
        }

    private fun wholeSides(sides: Expression, count: Double): Int =
        count.takeIf { it == kotlin.math.floor(it) && it >= KernelProfile.MIN_POLYGON_POINTS && it <= Int.MAX_VALUE }?.toInt()
            ?: throw InstructionFailure("a polygon has a whole number of sides, three or more, not '${sides.toMaths()}'")

    /** [solid]'s profile, drawn on the XY plane at its offset, turned about the Y axis. */
    private fun revolution(
        scope: String,
        solid: Solid.Revolution,
        length: (Expression, String) -> Double,
        values: (String) -> Quantity?,
        angle: (Expression) -> Double,
    ): Body {
        val at = Vec2(length(solid.x, "x"), length(solid.y, "y"))
        val profile = drawn(solid.profile, at, length, values)
            ?: throw InstructionFailure("a script turns a profile it draws, or a sketch's regions")
        val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return kernel(null, Solids.revolve(profile, Frame.WORLD, yAxis, angle(solid.angle), scope + solid.name, tolerance))
    }

    /**
     * [source] and its copies by [solid]'s steps, added into one volume in pairs: each copy's faces named after the
     * pattern, its place from 2 on, then the source's own names.
     */
    private fun pattern(
        scope: String,
        solid: Solid.Pattern,
        source: Body,
        values: (String) -> Quantity?,
        paths: Map<Solid.Pattern.Step.Path, SweepPath>,
    ): Body {
        val count = measure(solid.count, Dimension.NONE, "count", values)
        if (!Repeats.isCount(count)) {
            throw InstructionFailure("count '${solid.count.toMaths()}' is not a whole number from 2 to ${Repeats.MAX_COPIES}")
        }
        fun length(expression: Expression, what: String) = measure(expression, Dimension.LENGTH, what, values)
        val steps = when (val step = solid.step) {
            is Solid.Pattern.Step.Along -> Repeats.along(axisOf(step.axis), length(step.spacing, "spacing"), count.toInt())
            is Solid.Pattern.Step.Path -> Repeats.alongPath(paths.getValue(step), null, count.toInt(), false, tolerance.linear)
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
                Solid.Blended.Rounding.FILLET -> Blends.filletMade(body, edges, size, scope + solid.name, tolerance)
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
