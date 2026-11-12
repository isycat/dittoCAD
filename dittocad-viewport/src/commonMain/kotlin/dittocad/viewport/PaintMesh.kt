package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/** A plane as its unit [normal] and its [offset] along it from the origin; a point's distance is positive in front. */
internal class PlaneOf(val normal: Vec3, val offset: Double) {
    fun distance(point: Vec3): Double = (normal dot point) - offset

    fun distance(x: Double, y: Double, z: Double): Double = normal.x * x + normal.y * y + normal.z * z - offset
}

/**
 * Triangles as the viewport paints them. Each corner has a place, a normal and the id of its face; each triangle has
 * three corners, wound counterclockwise about the outward normal, and its plane. Corners belong to one face, so a face's colour never bleeds into its
 * neighbour's.
 */
internal class PaintMesh {
    private val places = Doubles()
    private val normals = Doubles()

    private val faces = Ints()
    private val corners = Ints()
    private val planes = mutableListOf<PlaneOf>()

    val triangleCount: Int get() = planes.size
    val cornerCount: Int get() = faces.size

    fun place(corner: Int): Vec3 = Vec3(places[corner * AXES], places[corner * AXES + 1], places[corner * AXES + 2])

    fun normal(corner: Int): Vec3 = Vec3(normals[corner * AXES], normals[corner * AXES + 1], normals[corner * AXES + 2])

    /** Coordinate [axis], 0 to 2, of corner [corner]'s place, read without making a vector. */
    fun placeAxis(corner: Int, axis: Int): Double = places[corner * AXES + axis]

    /** Coordinate [axis], 0 to 2, of corner [corner]'s normal, read without making a vector. */
    fun normalAxis(corner: Int, axis: Int): Double = normals[corner * AXES + axis]

    fun faceOf(corner: Int): Int = faces[corner]

    /** Corner [which], 0 to 2, of triangle [triangle]. */
    fun corner(triangle: Int, which: Int): Int = corners[triangle * CORNERS + which]

    fun plane(triangle: Int): PlaneOf = planes[triangle]

    /** A new corner; returns its index. */
    fun addCorner(place: Vec3, normal: Vec3, face: Int): Int {
        places.add(place.x)
        places.add(place.y)
        places.add(place.z)
        normals.add(normal.x)
        normals.add(normal.y)
        normals.add(normal.z)
        faces.add(face)
        return cornerCount - 1
    }

    /** A new triangle on [plane]; returns its index. */
    fun addTriangle(a: Int, b: Int, c: Int, plane: PlaneOf): Int {
        corners.add(a)
        corners.add(b)
        corners.add(c)
        planes.add(plane)
        return triangleCount - 1
    }

    /** The corner [fraction] of the way from [from] to [to], on the face of [from]. */
    fun addBetween(from: Int, to: Int, fraction: Double): Int {
        val place = place(from) + (place(to) - place(from)) * fraction
        val normal = (normal(from) + (normal(to) - normal(from)) * fraction).normalized()
        return addCorner(place, normal, faceOf(from))
    }

    companion object {
        const val AXES = 3
        const val CORNERS = 3

        /** [mesh] moved by the rigid [transform], each triangle on its plane as [moved] moves it. */
        fun moved(mesh: PaintMesh, transform: Transform, moved: (PlaneOf) -> PlaneOf): PaintMesh = PaintMesh().also { into ->
            for (corner in 0 until mesh.cornerCount) {
                val place = transform.point(mesh.place(corner))
                val normal = transform.direction(mesh.normal(corner))
                into.places.add(place.x)
                into.places.add(place.y)
                into.places.add(place.z)
                into.normals.add(normal.x)
                into.normals.add(normal.y)
                into.normals.add(normal.z)
                into.faces.add(mesh.faces[corner])
            }
            for (index in 0 until mesh.corners.size) into.corners.add(mesh.corners[index])
            mesh.planes.mapTo(into.planes, moved)
        }

        /**
         * Appends [other]'s corners and triangles to [into], each corner's face id as [faceOf] gives it; returns the
         * index the first of its triangles has there.
         */
        fun append(into: PaintMesh, other: PaintMesh, faceOf: (Int) -> Int): Int {
            val (firstCorner, firstTriangle) = into.cornerCount to into.triangleCount
            for (corner in 0 until other.cornerCount) {
                for (axis in 0 until AXES) {
                    into.places.add(other.places[corner * AXES + axis])
                    into.normals.add(other.normals[corner * AXES + axis])
                }
                into.faces.add(faceOf(other.faces[corner]))
            }
            for (index in 0 until other.corners.size) into.corners.add(firstCorner + other.corners[index])
            into.planes.addAll(other.planes)
            return firstTriangle
        }
    }
}

/**
 * A straight piece of an edge, painted as a line from [from] to [to]. Both ends are set off a hair outwards from the
 * faces it bounds, so it paints over them and under whatever is in front of it. [capsFrom] and [capsTo] say which ends
 * are the edge's own ends rather than places where the stroke was split; a line is squared off there. [faces] holds
 * the ids of the faces it bounds, whose marks tint it. A stroke between two triangles of a curved face has the
 * triangles' normals as [turning]; it is painted only where it outlines the face, one triangle facing the eye and the
 * other facing away. [along] holds, as [Along] codes, the planes of the partition it lies along, a hair to one side,
 * and those a squared-off end of it is on.
 */
internal class Stroke(
    val from: Vec3,
    val to: Vec3,
    val capsFrom: Boolean,
    val capsTo: Boolean,
    val faces: IntArray,
    val turning: Pair<Vec3, Vec3>?,
    val along: IntArray = IntArray(0),
) {
    /** Whether it is painted when seen from [eye]: an edge always, a curved face's stroke where it outlines the face. */
    fun shownFrom(viewer: Viewer): Boolean = turning?.let { (a, b) ->
        val towards = viewer.from(from)
        ((a dot towards) > 0.0) != ((b dot towards) > 0.0)
    } ?: true

    /** The pieces either side of [at], [fraction] of the way along. */
    fun splitAt(fraction: Double): Pair<Stroke, Stroke> {
        val at = from + (to - from) * fraction
        return Stroke(from, at, capsFrom, false, faces, turning, along.filter { !Along.endsTo(it) }.toIntArray()) to
            Stroke(at, to, false, capsTo, faces, turning, along.filter { !Along.endsFrom(it) }.toIntArray())
    }

    /** This stroke marked as lying along [node]'s plane, sorted to its [front] or its back. */
    fun along(node: Int, front: Boolean): Stroke = marked(Along.lying(node, front))

    /** This stroke marked as having its start, [atFrom], or its end on [node]'s plane. */
    fun ending(node: Int, atFrom: Boolean): Stroke = marked(Along.ending(node, atFrom))

    private fun marked(code: Int) = Stroke(from, to, capsFrom, capsTo, faces, turning, along + code)

    /** This stroke moved by the rigid [transform]. */
    fun moved(transform: Transform) = Stroke(
        transform.point(from),
        transform.point(to),
        capsFrom,
        capsTo,
        faces,
        turning?.let { (a, b) -> transform.direction(a) to transform.direction(b) },
        along,
    )
}

/**
 * How a stroke is placed by a plane of the partition, in one code with the plane's node. One lying along the plane is
 * sorted to its front and a copy of it to its back: the one on the eye's side of the plane is painted, after all that
 * is behind the plane; where the plane is seen edge-on, each paints the half of the line on its own side. One with a
 * squared-off end on the plane, at its start or its end, is butted there where the plane is seen edge-on, so the
 * square does not reach across the plane's line.
 */
internal object Along {
    fun lying(node: Int, front: Boolean): Int = (node shl SHIFT) or (if (front) FRONT else 0)

    fun ending(node: Int, atFrom: Boolean): Int = (node shl SHIFT) or (if (atFrom) FROM else TO)

    fun node(code: Int): Int = code ushr SHIFT

    fun front(code: Int): Boolean = code and FRONT != 0

    fun endsFrom(code: Int): Boolean = code and FROM != 0

    fun endsTo(code: Int): Boolean = code and TO != 0

    private const val FRONT = 2
    private const val FROM = 4
    private const val TO = 8
    private const val SHIFT = 4
}
