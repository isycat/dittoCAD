package dittocad.code

/** A construction plane through the origin, named by the axes it spans; its normal is the third axis. */
enum class Plane { XY, XZ, YZ }

enum class Axis { X, Y, Z }

/** A closed outline drawn on a plane, with its sizes as expressions. */
sealed interface Profile {
    /** A rectangle with one corner at the plane's origin, [width] along its first axis and [height] along its second. */
    data class Rectangle(val width: Expression, val height: Expression) : Profile

    /** A circle centred on the plane's origin. */
    data class Circle(val radius: Expression) : Profile

    /**
     * A regular polygon of [sides] centred on the plane's origin, its corners on a circle of [radius], the first turned
     * [angle] from the plane's first axis towards its second; given [walls], one a side, each wall stands that much
     * further out than the regular polygon's.
     */
    data class Polygon(val radius: Expression, val sides: Expression, val angle: Expression, val walls: List<Expression> = emptyList()) :
        Profile

    /**
     * The regions of the sketch bound to the script's sketch input [input], those [regions] names or all of them, drawn
     * where the sketch lies: an extrusion of them sweeps along the sketch's normal, its plane and origin left as they are.
     */
    data class Sketched(val input: String, val regions: List<String>? = null) : Profile

    /**
     * The region of the flat face bound to the script's face input [input], in every piece the model splits it into,
     * where the face lies: an extrusion of it sweeps along the face's outward normal, as a press-pull does.
     */
    data class Faced(val input: String) : Profile
}

data class Point(val x: Expression, val y: Expression, val z: Expression) {
    val coordinates: List<Expression> get() = listOf(x, y, z)

    companion object {
        val ORIGIN = Point(Expression.ZERO_LENGTH, Expression.ZERO_LENGTH, Expression.ZERO_LENGTH)
    }
}

/**
 * An instruction that makes a solid: the same instructions whether the window or a script wrote them. Equal
 * instructions make equal solids, which is what lets each one's result be cached.
 */
sealed interface Solid {
    /**
     * [profile] drawn on [plane], moved to [origin], swept [distance] along the plane's normal, or the other way where
     * the distance is negative. Its faces are named after [name].
     */
    data class Extrusion(
        val name: String,
        val profile: Profile,
        val distance: Expression,
        val plane: Plane = Plane.XY,
        val origin: Point = Point.ORIGIN,
    ) : Solid

    /**
     * [profile] drawn on the XY plane with its origin moved to ([x], [y]), turned [angle] about the Y axis, as a
     * right hand turns about it: a full turn closes on itself, less leaves the profile as a face at each end. A sketch's
     * regions ([Profile.Sketched]) turn where the sketch lies, about its own [axis] through its origin, X or Y, or about
     * its line [line], by the line's id in the sketch, taken on without end. Its faces are named after [name].
     */
    data class Revolution(
        val name: String,
        val profile: Profile,
        val x: Expression,
        val y: Expression,
        val angle: Expression,
        val axis: Axis = Axis.Y,
        val line: String? = null,
    ) : Solid

    /** A ball of [radius] about [centre]. Its faces are named after [name]. */
    data class Sphere(val name: String, val radius: Expression, val centre: Point = Point.ORIGIN) : Solid

    /**
     * An involute gear of [kind], cut by the standard rack: [teeth] of [module] at [pressureAngle], [width] up from the XY
     * plane, an external or internal gear about the Z axis and a rack along X with its teeth along Y. Its teeth lean
     * [helix] at the pitch circle, right-handed for a positive angle, and turn back halfway up where it is a
     * [herringbone]. [size] is an external gear's bore radius, 0 for none, an internal gear's rim radius or a rack's
     * depth below its roots; [shift] is the profile shift in modules, [backlash] the thickness taken off each tooth.
     * For a straight [bevel] gear the width runs along the pitch cone and the module is measured at its large end.
     * Its faces are named after [name].
     */
    data class Gear(
        val name: String,
        val kind: GearKind,
        val module: Expression,
        val teeth: Expression,
        val width: Expression,
        val pressureAngle: Expression,
        val helix: Expression,
        val herringbone: Boolean,
        val size: Expression,
        val shift: Expression,
        val backlash: Expression,
        val bevel: Bevel? = null,
        val worm: Worm? = null,
    ) : Solid {
        data class Bevel(val mateTeeth: Expression, val shaftAngle: Expression)

        /** A worm counts its starts as teeth. A wheel has its own teeth and reads the starts on its mate. */
        data class Worm(val lead: Expression, val pitchRadius: Expression, val mateStarts: Expression?)

        /** What a gear's teeth are cut into, and what its [size] is. */
        enum class GearKind { EXTERNAL, INTERNAL, RACK }
    }

    data class Moved(val solid: Solid, val offset: Point) : Solid

    data class Rotated(val solid: Solid, val axis: Axis, val angle: Expression) : Solid

    /**
     * [solid] and copies of it, [count] in all, each moved one more [step] from the last, as one volume. The copies'
     * faces are named after [name], their place in it from 2 on, then the source's own names.
     */
    data class Pattern(val name: String, val solid: Solid, val count: Expression, val step: Step) : Solid {
        /** How each copy is placed from the one before. */
        sealed interface Step {
            /** A further [spacing] along [axis], against it for a negative spacing. */
            data class Along(val axis: Axis, val spacing: Expression) : Step

            /**
             * Round the line along [axis] through [origin], as a right hand turns about it: spread evenly round a whole
             * turn, or over less from the source to the last copy, [angle] in all.
             */
            data class Around(val axis: Axis, val angle: Expression, val origin: Point = Point.ORIGIN) : Step

            data class Path(val input: String, val curves: List<String> = emptyList()) : Step
        }

        companion object {
            /** The most a pattern holds with its source, in a script or in the window: its loop is bounded. */
            const val MAX_COUNT = 1000
        }
    }

    /**
     * [solid] reflected in the plane parallel to [plane] that lies [offset] along its normal from the origin. The image's
     * faces are named after [name], then the source's own names.
     */
    data class Mirrored(val name: String, val solid: Solid, val plane: Plane, val offset: Expression = Expression.ZERO_LENGTH) : Solid

    /**
     * [solid] cut by the plane parallel to [plane] that lies [offset] along the axis it is named without (Z for XY, Y for
     * XZ, X for YZ) from the origin: what lies beyond the plane along that axis is cut away, or what lies before it where
     * [flipped]. The face the cut leaves is named after [name].
     */
    data class CutByPlane(
        val name: String,
        val solid: Solid,
        val plane: Plane,
        val offset: Expression = Expression.ZERO_LENGTH,
        val flipped: Boolean = false,
    ) : Solid

    /**
     * The edges of [solid] rounded ([Rounding.FILLET]) or bevelled ([Rounding.CHAMFER]) by [size]: those round the
     * faces [faces] picks, or every edge of the solid where it picks none. A pick is the tail of a face's name within
     * the solid: `"top"`, `"box0.top"`. The blend's faces are named after [name].
     */
    data class Blended(
        val name: String,
        val solid: Solid,
        val rounding: Rounding,
        val size: Expression,
        val faces: List<String> = emptyList(),
    ) : Solid {
        /** How the edges are blended, [word]; its size is its [sizeWord]. */
        enum class Rounding(val word: String, val sizeWord: String) {
            FILLET("fillet", "radius"),
            CHAMFER("chamfer", "distance"),
        }
    }

    /**
     * [solid] hollowed to walls of [thickness], open at the faces [open] picks, or closed all round where it picks
     * none. The hollow's faces are named after [name].
     */
    data class Shelled(val name: String, val solid: Solid, val thickness: Expression, val open: List<String> = emptyList()) : Solid

    /**
     * The faces of [solid] that [faces] picks, tilted [angle] about where each meets the XY plane through the origin,
     * narrowing the solid above it. The drafted faces are named after [name].
     */
    data class Drafted(val name: String, val solid: Solid, val angle: Expression, val faces: List<String>) : Solid

    data class Union(val solids: List<Solid>) : Solid

    data class Subtraction(val target: Solid, val tools: List<Solid>) : Solid

    data class Intersection(val solids: List<Solid>) : Solid
}

/** The solids this one is made from directly. */
val Solid.parts: List<Solid>
    get() = when (this) {
        is Solid.Extrusion, is Solid.Revolution, is Solid.Sphere, is Solid.Gear -> emptyList()
        is Solid.Moved -> listOf(solid)
        is Solid.Rotated -> listOf(solid)
        is Solid.Pattern -> listOf(solid)
        is Solid.Mirrored -> listOf(solid)
        is Solid.CutByPlane -> listOf(solid)
        is Solid.Blended -> listOf(solid)
        is Solid.Shelled -> listOf(solid)
        is Solid.Drafted -> listOf(solid)
        is Solid.Union -> solids
        is Solid.Subtraction -> listOf(target) + tools
        is Solid.Intersection -> solids
    }

/** The expressions this instruction itself reads, not those of its parts. */
val Solid.expressions: List<Expression>
    get() = when (this) {
        is Solid.Extrusion -> listOf(distance) + origin.coordinates + profile.sizes
        is Solid.Revolution -> listOf(x, y, angle) + profile.sizes
        is Solid.Sphere -> listOf(radius) + centre.coordinates
        is Solid.Gear -> worm?.let { listOfNotNull(teeth, width, pressureAngle, backlash, it.lead, it.pitchRadius, it.mateStarts) }
            ?: (
                listOf(module, teeth, width, pressureAngle, helix, size, shift, backlash) +
                    listOfNotNull(bevel?.mateTeeth, bevel?.shaftAngle)
                )
        is Solid.Moved -> offset.coordinates
        is Solid.Rotated -> listOf(angle)
        is Solid.Pattern -> listOf(count) + when (step) {
            is Solid.Pattern.Step.Along -> listOf(step.spacing)
            is Solid.Pattern.Step.Around -> listOf(step.angle) + step.origin.coordinates
            is Solid.Pattern.Step.Path -> emptyList()
        }
        is Solid.Mirrored -> listOf(offset)
        is Solid.CutByPlane -> listOf(offset)
        is Solid.Blended -> listOf(size)
        is Solid.Shelled -> listOf(thickness)
        is Solid.Drafted -> listOf(angle)
        is Solid.Union, is Solid.Subtraction, is Solid.Intersection -> emptyList()
    }

/** The sizes a profile is drawn with. */
val Profile.sizes: List<Expression>
    get() = when (this) {
        is Profile.Rectangle -> listOf(width, height)
        is Profile.Circle -> listOf(radius)
        is Profile.Polygon -> listOf(radius, sides, angle) + walls
        is Profile.Sketched, is Profile.Faced -> emptyList()
    }

/** The input whose outline a profile is drawn as: a sketch's or a face's; null for one the script draws itself. */
val Profile.outlineInput: String?
    get() = when (this) {
        is Profile.Sketched -> input
        is Profile.Faced -> input
        is Profile.Rectangle, is Profile.Circle, is Profile.Polygon -> null
    }

/** The sketch and face inputs whose outlines the instruction and its parts sweep. */
fun Solid.outlinesRead(): Set<String> = when (this) {
    is Solid.Extrusion -> setOfNotNull(profile.outlineInput)
    is Solid.Revolution -> setOfNotNull(profile.outlineInput)
    else -> parts.flatMapTo(HashSet()) { it.outlinesRead() }
}

fun Solid.pathsRead(): Set<Solid.Pattern.Step.Path> =
    parts.flatMapTo(mutableSetOf()) { it.pathsRead() } + listOfNotNull((this as? Solid.Pattern)?.step as? Solid.Pattern.Step.Path)

/** Every extrusion in the instruction, in the order a reader meets them. */
val Solid.extrusions: List<Solid.Extrusion>
    get() = if (this is Solid.Extrusion) listOf(this) else parts.flatMap { it.extrusions }

/** Every revolution in the instruction, in the order a reader meets them. */
val Solid.revolutions: List<Solid.Revolution>
    get() = if (this is Solid.Revolution) listOf(this) else parts.flatMap { it.revolutions }

/** Names the instruction and its parts read. */
fun Solid.readNames(): Set<String> = expressions.flatMap { it.readNames() }.toSet() + parts.flatMap { it.readNames() }
