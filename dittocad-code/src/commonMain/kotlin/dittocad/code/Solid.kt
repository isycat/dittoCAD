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
     * right hand turns about it: a full turn closes on itself, less leaves the profile as a face at each end. Its faces
     * are named after [name].
     */
    data class Revolution(val name: String, val profile: Profile, val x: Expression, val y: Expression, val angle: Expression) : Solid

    data class Moved(val solid: Solid, val offset: Point) : Solid

    data class Rotated(val solid: Solid, val axis: Axis, val angle: Expression) : Solid

    data class Union(val solids: List<Solid>) : Solid

    data class Subtraction(val target: Solid, val tools: List<Solid>) : Solid

    data class Intersection(val solids: List<Solid>) : Solid
}

/** The solids this one is made from directly. */
val Solid.parts: List<Solid>
    get() = when (this) {
        is Solid.Extrusion, is Solid.Revolution -> emptyList()
        is Solid.Moved -> listOf(solid)
        is Solid.Rotated -> listOf(solid)
        is Solid.Union -> solids
        is Solid.Subtraction -> listOf(target) + tools
        is Solid.Intersection -> solids
    }

/** The expressions this instruction itself reads, not those of its parts. */
val Solid.expressions: List<Expression>
    get() = when (this) {
        is Solid.Extrusion -> listOf(distance) + origin.coordinates + profile.sizes
        is Solid.Revolution -> listOf(x, y, angle) + profile.sizes
        is Solid.Moved -> offset.coordinates
        is Solid.Rotated -> listOf(angle)
        is Solid.Union, is Solid.Subtraction, is Solid.Intersection -> emptyList()
    }

/** The sizes a profile is drawn with. */
val Profile.sizes: List<Expression>
    get() = when (this) {
        is Profile.Rectangle -> listOf(width, height)
        is Profile.Circle -> listOf(radius)
    }

/** Every extrusion in the instruction, in the order a reader meets them. */
val Solid.extrusions: List<Solid.Extrusion>
    get() = if (this is Solid.Extrusion) listOf(this) else parts.flatMap { it.extrusions }

/** Names the instruction and its parts read. */
fun Solid.readNames(): Set<String> = expressions.flatMap { it.readNames() }.toSet() + parts.flatMap { it.readNames() }
