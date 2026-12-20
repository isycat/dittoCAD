package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs

/**
 * Screw threads as files model them: a screw at its nominal size in a hole at its thread's minor size, so the two
 * overlap by the depth of the thread along the length they engage (regression case 572). A STEP file carries no thread,
 * only the two cylinders; the band between them is a screw in its tapped hole, not two parts in each other's space.
 */
internal object Threads {
    /**
     * Whether [piece], where two parts overlap, is a thread's engagement and nothing more: a screw's cylinder outside
     * and a hole's cylinder on the same axis inside, at the outer and minor diameters of a standard thread, every edge
     * of the piece within the screw (the hole's mouth however the face it opens in lies, a drill point's cone, the
     * screw's chamfered tip, a fillet, the side of a part the screw comes out of), and no fuller than the band between
     * the two cylinders along the length it spans. A screw run through solid material past its hole overlaps by more than that band, and is a
     * collision; so is a pin in a hole no thread has.
     */
    fun engaged(piece: Body, mass: MassProperties): Boolean {
        val cylinders = piece.faces.mapNotNull { face -> (face.surface as? Cylinder)?.let { it to face.forward } }
        val outside = cylinders.filter { it.second }.map { it.first }
        val inside = cylinders.filterNot { it.second }.map { it.first }
        val points = pointsOf(piece)
        return outside.any { screw ->
            inside.any { hole ->
                coaxial(screw.frame, hole.frame) && threadOf(2 * screw.radius, 2 * hole.radius) &&
                    points.all { offAxis(it, screw.frame) <= screw.radius + SIZE } &&
                    mass.volume <= bandOf(points, screw, hole) * (1 + FULLER) + TINY
            }
        }
    }

    /**
     * Whether a screw's cylinder of [one] or [other] and a hole's cylinder of the other lie on one axis at the outer and
     * minor diameters of a standard thread: where they do, what is in both may be the thread's engagement, no collision, and
     * only the overlap itself tells ([engaged]).
     */
    fun mayEngage(one: Body, other: Body): Boolean {
        fun cylinders(body: Body, outward: Boolean) = body.faces.mapNotNull { face ->
            (face.surface as? Cylinder)?.takeIf { face.forward == outward }
        }
        fun screwIn(screws: Body, holes: Body) = cylinders(screws, true).let { outside ->
            outside.isNotEmpty() && cylinders(holes, false).any { hole ->
                outside.any { screw -> coaxial(screw.frame, hole.frame) && threadOf(2 * screw.radius, 2 * hole.radius) }
            }
        }
        return screwIn(one, other) || screwIn(other, one)
    }

    /**
     * [piece], where two parts overlap, without the band a thread engages in, where it lies about a screw's cylinder and
     * a hole's cylinder on the same axis, at the outer and minor diameters of a standard thread: what is left is where
     * they truly take up the same space, as a screw run on through solid material past its hole, its tip in the hole's
     * drill point, or its head's fillet in the hole's mouth; nothing where the thread is all there is. Null where the
     * piece lies about no thread, or the kernel could not take the band out of it.
     */
    fun withoutThread(piece: Body): Body? {
        val cylinders = piece.faces.mapNotNull { face -> (face.surface as? Cylinder)?.let { Triple(it, face.forward, face) } }
        val (screw, hole) = cylinders.filter { it.second }.firstNotNullOfOrNull { (screw, _, _) ->
            cylinders.filterNot { it.second }.firstOrNull { (hole, _, _) ->
                coaxial(screw.frame, hole.frame) && threadOf(2 * screw.radius, 2 * hole.radius)
            }?.let { (hole, _, _) -> screw to hole }
        } ?: return null
        // The band runs along each length of the hole's wall in the piece, and no further: past the hole, the screw is in
        // solid material, and all of it there is a collision.
        val walls = cylinders.filter { (wall, outward, _) ->
            !outward && abs(wall.radius - hole.radius) <= SIZE &&
                coaxial(wall.frame, hole.frame)
        }
        return walls.fold(piece as Body?) { left, (_, _, wall) ->
            val rest = left?.takeUnless { it.isEmpty } ?: return@fold left
            val along = pointsOf(wall).map { (it - screw.frame.origin) dot screw.frame.z }
            bandAlong(screw, hole, along.min(), along.max())?.let { band -> (Booleans.subtract(rest, band) as? Outcome.Done)?.value }
        }
    }

    /** The band between [screw]'s and [hole]'s cylinders, a little past each, from [from] to [to] along the screw's axis. */
    private fun bandAlong(screw: Cylinder, hole: Cylinder, from: Double, to: Double): Body? {
        val start = Frame.fromZ(screw.frame.origin + screw.frame.z * from, screw.frame.z)
        val outer = Solids.cylinder(screw.radius + MARGIN, to - from, "thread", start) as? Outcome.Done ?: return null
        val inner = Solids.cylinder(hole.radius - MARGIN, to - from, "thread", start) as? Outcome.Done ?: return null
        return (Booleans.subtract(outer.value, inner.value) as? Outcome.Done)?.value
    }

    /** Points along every edge of [wall], its ends and between. */
    private fun pointsOf(wall: Face): List<Vec3> = pointsOf(wall.edges)

    private fun pointsOf(edges: List<Edge>): List<Vec3> = edges.flatMap { edge ->
        (0..EDGE_STEPS).map { step -> edge.curve.point(edge.start + (edge.end - edge.start) * step / EDGE_STEPS) }
    }

    /** Points along every edge of [piece], its ends and between. */
    private fun pointsOf(piece: Body): List<Vec3> = pointsOf(piece.edges)

    /** The volume between [screw]'s and [hole]'s cylinders along the length of their axis [points] span. */
    private fun bandOf(points: List<Vec3>, screw: Cylinder, hole: Cylinder): Double {
        val along = points.map { (it - screw.frame.origin) dot screw.frame.z }
        val length = if (along.isEmpty()) 0.0 else along.max() - along.min()
        return PI * (screw.radius * screw.radius - hole.radius * hole.radius) * length
    }

    /** Whether [a] and [b] are the frames of surfaces about one axis. */
    private fun coaxial(a: Frame, b: Frame): Boolean =
        abs(abs(a.z dot b.z) - 1.0) <= ANGLE && offAxis(b.origin, a) <= SIZE && offAxis(b.origin + b.z, a) <= SIZE

    private fun offAxis(point: Vec3, axis: Frame): Double = ((point - axis.origin) cross axis.z).length

    /**
     * Whether a screw [outer] millimetres across in a hole [minor] across is a standard thread engaged: [outer] a
     * thread's nominal size and [minor] between its external thread's minor diameter and its tap drill, for one of its
     * pitches.
     */
    fun threadOf(outer: Double, minor: Double): Boolean = PITCHES.any { (nominal, pitches) ->
        abs(outer - nominal) <= SIZE * 2 &&
            pitches.any { pitch -> minor in (nominal - EXTERNAL_MINOR * pitch - SIZE * 2)..(nominal - pitch + SIZE * 2) }
    }

    private const val INCH = 25.4

    /**
     * Standard threads, each nominal diameter in millimetres with its pitches: ISO 261 metric coarse and fine, M1 to
     * M64, and unified coarse and fine (UNC, UNF), #2 to 1 inch.
     */
    private val PITCHES: List<Pair<Double, List<Double>>> = listOf(
        1.0 to listOf(0.25, 0.2),
        1.2 to listOf(0.25, 0.2),
        1.4 to listOf(0.3, 0.2),
        1.6 to listOf(0.35, 0.2),
        2.0 to listOf(0.4, 0.25),
        2.5 to listOf(0.45, 0.35),
        3.0 to listOf(0.5, 0.35),
        3.5 to listOf(0.6, 0.35),
        4.0 to listOf(0.7, 0.5),
        5.0 to listOf(0.8, 0.5),
        6.0 to listOf(1.0, 0.75),
        7.0 to listOf(1.0, 0.75),
        8.0 to listOf(1.25, 1.0, 0.75),
        10.0 to listOf(1.5, 1.25, 1.0, 0.75),
        12.0 to listOf(1.75, 1.5, 1.25, 1.0),
        14.0 to listOf(2.0, 1.5, 1.25, 1.0),
        16.0 to listOf(2.0, 1.5, 1.0),
        18.0 to listOf(2.5, 2.0, 1.5, 1.0),
        20.0 to listOf(2.5, 2.0, 1.5, 1.0),
        22.0 to listOf(2.5, 2.0, 1.5, 1.0),
        24.0 to listOf(3.0, 2.0, 1.5, 1.0),
        27.0 to listOf(3.0, 2.0, 1.5),
        30.0 to listOf(3.5, 2.0, 1.5),
        33.0 to listOf(3.5, 2.0, 1.5),
        36.0 to listOf(4.0, 3.0, 2.0, 1.5),
        42.0 to listOf(4.5, 3.0, 2.0),
        48.0 to listOf(5.0, 3.0, 2.0),
        56.0 to listOf(5.5, 4.0, 3.0, 2.0),
        64.0 to listOf(6.0, 4.0, 3.0, 2.0),
    ) + listOf(
        0.086 to listOf(56, 64),
        0.112 to listOf(40, 48),
        0.138 to listOf(32, 40),
        0.164 to listOf(32, 36),
        0.190 to listOf(24, 32),
        0.25 to listOf(20, 28),
        0.3125 to listOf(18, 24),
        0.375 to listOf(16, 24),
        0.4375 to listOf(14, 20),
        0.5 to listOf(13, 20),
        0.625 to listOf(11, 18),
        0.75 to listOf(10, 16),
        1.0 to listOf(8, 12),
    ).map { (inches, perInch) -> inches * INCH to perInch.map { INCH / it } }

    // An external thread's minor diameter is its nominal less this many pitches (ISO 68-1, d3); a hole is modelled
    // somewhere from there to its tap drill, the nominal less one pitch.
    private const val EXTERNAL_MINOR = 1.2269

    // How far, in millimetres, sizes and axes may be from each other and still be the same: files give them to microns.
    private const val SIZE = 0.01

    // Points taken along each edge of a piece, past its ends, to find where it lies.
    private const val EDGE_STEPS = 16

    // How far past the screw's and the hole's sizes the band taken out reaches, in millimetres: so no sliver of either
    // surface is left of the piece, and less than the thinnest overlap that counts.
    private const val MARGIN = 0.005

    // How much fuller than the band between its cylinders a thread's piece may measure: the measuring's own error.
    private const val FULLER = 1e-3

    // Cubic millimetres a thread's piece may measure past its band: next to nothing.
    private const val TINY = 1e-6

    // How far from parallel, as one less the cosine of their angle, two axes may be and still be one.
    private const val ANGLE = 1e-6
}
