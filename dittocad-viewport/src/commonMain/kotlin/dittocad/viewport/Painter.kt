package dittocad.viewport

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One view of a [DepthOrder], ready for the GPU to draw in a single call with no depth buffer. [positions] holds
 * pixel coordinates, x then y, three corners per triangle, back to front. [colors] holds each corner's ARGB.
 * [faces] holds each triangle's face id, or 0 for an edge's.
 */
class Painted(val positions: FloatArray, val colors: IntArray, val faces: IntArray)

/**
 * How a view is painted, besides its faces' own colours:
 * - [marks]: a mark per face id, index 0 unused;
 * - [edges]: the colour edges are painted in;
 * - [lineWidth]: the edges' width in pixels;
 * - [sheets]: each sheet's colour, as ARGB, its alpha the most of it that shows, in the order the sheets were given.
 */
class Look(val marks: List<Mark?>, val edges: Rgb, val lineWidth: Double, val sheets: List<Int> = emptyList())

/**
 * Paints views of [order], one per camera. Faces are lit by a key light from above and left of the view, by a light
 * at the eye that keeps every face seen readable, and by a soft highlight. Faces turned away from the eye are left
 * out. Edges become strokes whose sides fade over a pixel, so they are smooth without multisampling and cover the
 * faces' own stepped borders.
 */
class Painter(private val order: DepthOrder) {
    private val mesh = order.mesh
    private val xs = FloatArray(mesh.cornerCount)
    private val ys = FloatArray(mesh.cornerCount)
    private val depths = DoubleArray(mesh.cornerCount)
    private val shades = IntArray(mesh.cornerCount)

    // Each corner lit, as the camera it was last lit for sees it: marks change it, the light only with the camera.
    private val lit = IntArray(mesh.cornerCount)
    private var litFor: Camera? = null

    // A frame's triangles as they are added, kept from frame to frame so a frame grows into what the last one needed.
    private val out = Out()

    // The order a frame paints in, kept from frame to frame.
    private val ordered = IntArray(order.items)

    // Each stroke's colour with the look last painted with: it changes with the look, never with the view.
    private var colored: Pair<Look, IntArray>? = null

    // The last frame painted, with what it was painted for: asked again, it is given again; with only the look
    // changed, as when the pointer lights another face, its corners are coloured again where they are.
    private var last: Frame? = null

    /**
     * [order] as [camera] sees it in a [width] by [height] image, with [look]. Nothing is painted twice: the same view
     * with the same look is the frame painted last, and the same view with another look that frame coloured anew.
     */
    fun paint(camera: Camera, width: Int, height: Int, look: Look): Painted {
        val before = last?.takeIf { it.isOf(camera, width, height) }
        if (before != null) {
            if (before.look === look) return before.painted
            if (before.colours.recolourable) return recoloured(before, look).also { last = it }.painted
        }
        val view = View(camera, width, height)
        project(view)
        shade(view, look)
        out.clear()
        val colors = strokeColours(look)
        val strokes = StrokePainter(view, look)
        val halves = Halves(order, camera, view, look.lineWidth)
        val viewer = camera.viewer
        for (code in order.order(viewer, ordered)) {
            if (code >= 0) {
                if (viewer.over(mesh.plane(code)) > 0.0) triangle(code, view, out)
            } else {
                val stroke = order.strokes[-1 - code]
                if (stroke.shownFrom(viewer) && halves.shows(stroke)) {
                    strokes.paint(stroke, colors[-1 - code], out, halves, -1 - code)
                }
            }
        }
        val painted = out.painted()
        last = Frame(camera, width to height, look, painted, Sources(out.sources(), out.alphas(), out.recolourable))
        return painted
    }

    /** [frame] with [look]: every corner where it was, coloured as [look] colours its face or its stroke. */
    private fun recoloured(frame: Frame, look: Look): Frame {
        shade(View(frame.camera, frame.size.first, frame.size.second), look)
        val strokes = strokeColours(look)
        val sources = frame.colours.sources
        val colors = IntArray(sources.size) { index ->
            val source = sources[index]
            if (source >= 0) shades[source] else withAlpha(strokes[-1 - source], frame.colours.alphas[index].toDouble())
        }
        val painted = Painted(frame.painted.positions, colors, frame.painted.faces)
        return Frame(frame.camera, frame.size, look, painted, frame.colours)
    }

    private fun strokeColours(look: Look): IntArray = colored?.takeIf { it.first === look }?.second
        ?: IntArray(order.strokes.size) { colorOf(order.strokes[it], look) }.also { colored = look to it }

    /** A frame painted, with what it was painted for: [camera], an image [size] wide and high, and [look]. */
    private class Frame(val camera: Camera, val size: Pair<Int, Int>, val look: Look, val painted: Painted, val colours: Sources) {
        fun isOf(camera: Camera, width: Int, height: Int) = this.camera == camera && size.first == width && size.second == height
    }

    /**
     * Where each corner of a frame takes its colour from: a corner of the mesh, at or above zero, else a stroke, -1 -
     * its index, as opaque as its alpha; [recolourable] unless a corner was cut at the near plane, mixed from two.
     */
    private class Sources(val sources: IntArray, val alphas: FloatArray, val recolourable: Boolean)

    private fun project(view: View) {
        for (corner in 0 until mesh.cornerCount) {
            val x = mesh.placeAxis(corner, 0) - view.eye.x
            val y = mesh.placeAxis(corner, 1) - view.eye.y
            val z = mesh.placeAxis(corner, 2) - view.eye.z
            val depth = x * view.forward.x + y * view.forward.y + z * view.forward.z
            depths[corner] = depth
            if (depth > view.near) {
                val over = view.over(depth)
                xs[corner] = (view.middleX + (x * view.right.x + y * view.right.y + z * view.right.z) * view.scale / over).toFloat()
                ys[corner] = (view.middleY - (x * view.up.x + y * view.up.y + z * view.up.z) * view.scale / over).toFloat()
            }
        }
    }

    private fun shade(view: View, look: Look) {
        val lighting = litFor != view.camera
        litFor = view.camera
        for (corner in 0 until mesh.cornerCount) {
            val face = mesh.faceOf(corner)
            // A sheet is unlit, as see-through as its colour and its fade there say.
            val sheet = order.sheetOf(face)
            if (sheet >= 0) {
                val colour = look.sheets.getOrElse(sheet) { 0 }
                shades[corner] = withAlpha(colour, (colour ushr ALPHA_SHIFT) / MAX_CHANNEL.toDouble() * mesh.fades[corner])
                continue
            }
            if (lighting) {
                val x = mesh.normalAxis(corner, 0)
                val y = mesh.normalAxis(corner, 1)
                lit[corner] = view.lit(order.colors[face], x, y, mesh.normalAxis(corner, 2))
            }
            shades[corner] = look.marks.getOrNull(face)?.let { blend(lit[corner], it) } ?: lit[corner]
        }
    }

    private fun triangle(triangle: Int, view: View, out: Out) {
        val a = mesh.corner(triangle, 0)
        val b = mesh.corner(triangle, 1)
        val c = mesh.corner(triangle, 2)
        val face = mesh.faceOf(a)
        if (depths[a] > view.near && depths[b] > view.near && depths[c] > view.near) {
            // Wholly off one side of the image, it covers nothing there is to see.
            if (beyond(xs[a], xs[b], xs[c], view.width) || beyond(ys[a], ys[b], ys[c], view.height)) return
            out.corner(xs[a], ys[a], shades[a], a)
            out.corner(xs[b], ys[b], shades[b], b)
            out.corner(xs[c], ys[c], shades[c], c)
            out.triangle(face)
        } else {
            clipped(intArrayOf(a, b, c), view, out, face)
        }
    }

    /** Whether three coordinates across the image, [size] wide that way, are all off the same side of it. */
    private fun beyond(p: Float, q: Float, r: Float, size: Float): Boolean = maxOf(p, q, r) < 0f || minOf(p, q, r) > size

    /** The part of a triangle that reaches past the eye's near plane: what is in front of the plane, as a fan. */
    private fun clipped(corners: IntArray, view: View, out: Out, face: Int) {
        val kept = mutableListOf<Pair<Vec3, Int>>()
        for (which in corners.indices) {
            val here = corners[which]
            val next = corners[(which + 1) % corners.size]
            if (depths[here] > view.near) kept += mesh.place(here) to shades[here]
            if ((depths[here] > view.near) != (depths[next] > view.near)) {
                val fraction = (view.near - depths[here]) / (depths[next] - depths[here])
                kept += mesh.place(here) + (mesh.place(next) - mesh.place(here)) * fraction to mix(shades[here], shades[next], fraction)
            }
        }
        for (index in 1 until kept.size - 1) {
            listOf(kept[0], kept[index], kept[index + 1]).forEach { (place, shade) ->
                val (x, y) = view.pixel(place)
                out.corner(x, y, shade, Out.MIXED)
            }
            out.triangle(face)
        }
    }
}

/**
 * Which part of each stroke a view paints. Of a stroke along a plane of the partition and its copy for the plane's
 * other side, the one on the eye's side is painted whole, after all that is behind the plane: so an edge is drawn over
 * both faces it bounds, at its full width, even where one of them is turned away. Where the view sees the plane
 * edge-on, so near it that points of the plane across the whole scene show less than half a line's width apart, the
 * line drawn along the plane shows on both of its sides on the screen, and each copy paints the half on its own side,
 * in its own place in the order: so an edge behind a face that the plane cuts in two is hidden by both halves of the
 * face, and an edge in view shows its full width.
 */
internal class Halves(private val order: DepthOrder, camera: Camera, view: View, lineWidth: Double) {
    private val orthographic = camera.orthographic
    private val facing = camera.facing
    private val eye = camera.eye
    private val viewer = camera.viewer

    // Pixels to a unit of the model at the target, and how close a plane's points must show to be seen edge-on.
    private val perUnit = view.scale / camera.distance
    private val within = lineWidth / 2
    private val seen = ByteArray(order.nodes)
    private val sides = ByteArray(order.nodes)

    /** For the stroke last [shows] said is painted: the way out of a plane on the side whose half is, or zero for all of it. */
    var side: Vec3 = Vec3.ZERO
        private set

    /** For that stroke, whether its start and its end are squared off: not where they are on a plane seen edge-on. */
    var capsFrom = false
        private set
    var capsTo = false
        private set

    /** Whether any of [stroke] is painted; [side], [capsFrom] and [capsTo] say how. */
    fun shows(stroke: Stroke): Boolean {
        side = Vec3.ZERO
        capsFrom = stroke.capsFrom
        capsTo = stroke.capsTo
        for (code in stroke.along) if (!take(code)) return false
        return true
    }

    /** Takes in what [code] says of the stroke being looked at; false where it leaves none of it to paint. */
    private fun take(code: Int): Boolean {
        val edgeOn = edgeOn(Along.node(code))
        when {
            Along.endsFrom(code) -> capsFrom = capsFrom && !edgeOn
            Along.endsTo(code) -> capsTo = capsTo && !edgeOn
            edgeOn -> side = checkNotNull(order.plane(Along.node(code))).normal.let { if (Along.front(code)) it else -it }
            else -> return Along.front(code) == eyeInFront(Along.node(code))
        }
        return true
    }

    /** Whether the eye is in front of [node]'s plane. */
    private fun eyeInFront(node: Int): Boolean {
        if (sides[node] == UNSEEN) sides[node] = if (viewer.over(checkNotNull(order.plane(node))) >= 0.0) FRONT else BACK
        return sides[node] == FRONT
    }

    private fun edgeOn(node: Int): Boolean {
        if (seen[node] == UNSEEN) {
            val plane = checkNotNull(order.plane(node))
            // How far apart the plane's points show: across the scene's depth in a parallel view, at the target from the eye.
            val apart = if (orthographic) abs(plane.normal dot facing) * order.size else abs(plane.distance(eye))
            seen[node] = if (apart * perUnit < within) EDGE_ON else SLANTED
        }
        return seen[node] == EDGE_ON
    }

    private companion object {
        const val UNSEEN: Byte = 0
        const val EDGE_ON: Byte = 1
        const val SLANTED: Byte = 2
        const val FRONT: Byte = 1
        const val BACK: Byte = 2
    }
}

/** A camera's view of a [width] by [height] pixel image: its basis, lights and projection, worked out once a frame. */
internal class View(val camera: Camera, width: Int, height: Int) {
    val eye = camera.eye
    val forward = camera.forward
    val right = camera.right
    val up = camera.up
    val middleX = width / 2.0
    val middleY = height / 2.0
    val scale = height / (2.0 * tan(camera.fieldOfView / 2))
    private val orthographic = camera.orthographic
    private val distance = camera.distance

    // Nearer than this, geometry is cut away rather than projected towards infinity; a parallel view cuts nothing.
    val near = if (orthographic) Double.NEGATIVE_INFINITY else camera.distance * NEAR

    /** What a point [depth] from the eye is scaled down by: its depth in perspective, the target's in a parallel view. */
    fun over(depth: Double): Double = if (orthographic) distance else depth

    private val toEye = camera.facing
    private val key = (up * KEY_UP - right * KEY_LEFT + toEye * KEY_TOWARDS).normalized()
    private val halfway = (key + toEye).normalized()

    /**
     * [colour] on a surface whose normal is ([nx], [ny], [nz]), lit: its share of the colour, then a share of white for
     * the highlight, the cosine to the halfway direction raised to the 24th power, its sharpness, by squaring.
     */
    fun lit(colour: Rgb, nx: Double, ny: Double, nz: Double): Int {
        fun dot(v: Vec3) = max(0.0, nx * v.x + ny * v.y + nz * v.z)
        val diffuse = AMBIENT + KEY * dot(key) + HEAD * dot(toEye)
        val toHalfway = dot(halfway)
        val squared = toHalfway * toHalfway
        val fourth = squared * squared
        val eighth = fourth * fourth
        val highlight = HIGHLIGHT * eighth * eighth * eighth
        fun channel(value: Int) = (value * diffuse + MAX_CHANNEL * highlight).toInt().coerceIn(0, MAX_CHANNEL)
        return (OPAQUE shl ALPHA_SHIFT) or (channel(colour.red) shl RED_SHIFT) or (channel(colour.green) shl GREEN_SHIFT) or
            channel(colour.blue)
    }

    /** Where [place], in front of the near plane, is in the image. */
    fun pixel(place: Vec3): Pair<Float, Float> {
        val offset = place - eye
        val depth = offset dot forward
        val over = over(depth)
        return (middleX + (offset dot right) * scale / over).toFloat() to (middleY - (offset dot up) * scale / over).toFloat()
    }

    val width = width.toFloat()
    val height = height.toFloat()

    /** How far the point ([x], [y], [z]) is in front of the eye, along the way it looks. */
    fun depthOf(x: Double, y: Double, z: Double): Double = (x - eye.x) * forward.x + (y - eye.y) * forward.y + (z - eye.z) * forward.z

    /** Where across the image the point ([x], [y], [z]), [depth] in front of the eye, is. */
    fun pixelX(x: Double, y: Double, z: Double, depth: Double): Float =
        (middleX + ((x - eye.x) * right.x + (y - eye.y) * right.y + (z - eye.z) * right.z) * scale / over(depth)).toFloat()

    /** Where down the image the point ([x], [y], [z]), [depth] in front of the eye, is. */
    fun pixelY(x: Double, y: Double, z: Double, depth: Double): Float =
        (middleY - ((x - eye.x) * up.x + (y - eye.y) * up.y + (z - eye.z) * up.z) * scale / over(depth)).toFloat()

    /** Whether [place] is in front of the near plane. */
    fun sees(place: Vec3): Boolean = ((place - eye) dot forward) > near

    private companion object {
        const val NEAR = 0.01
        const val AMBIENT = 0.24
        const val KEY = 0.46
        const val HEAD = 0.34
        const val HIGHLIGHT = 0.1
        const val KEY_UP = 0.6
        const val KEY_LEFT = 0.4
        const val KEY_TOWARDS = 0.7
    }
}

/** A frame's triangles as they are added, corner by corner. */
internal class Out {
    private val positions = Floats(INITIAL_CORNERS * 2)
    private val colors = Ints(INITIAL_CORNERS)
    private val faces = Ints(INITIAL_CORNERS / PaintMesh.CORNERS)

    // Where each corner's colour comes from, and its alpha where that is a stroke's: so a new look recolours the frame.
    private val sources = Ints(INITIAL_CORNERS)
    private val alphas = Floats(INITIAL_CORNERS)

    /** Whether every corner's colour comes from a corner of the mesh or a stroke, none mixed from two. */
    var recolourable = true
        private set

    /**
     * Adds a corner at ([x], [y]) in [argb], coloured from [source]: a corner of the mesh, at or above zero; a stroke,
     * -1 - its index, at [alpha]; or [MIXED].
     */
    fun corner(x: Float, y: Float, argb: Int, source: Int, alpha: Float = 1f) {
        positions.add(x)
        positions.add(y)
        colors.add(argb)
        sources.add(source)
        alphas.add(alpha)
        if (source == MIXED) recolourable = false
    }

    /** Ends the triangle of the last three corners, a triangle of face [face], 0 for an edge's. */
    fun triangle(face: Int) = faces.add(face)

    fun painted() = Painted(positions.toArray(), colors.toArray(), faces.toArray())

    fun sources(): IntArray = sources.toArray()

    fun alphas(): FloatArray = alphas.toArray()

    fun clear() {
        positions.clear()
        colors.clear()
        faces.clear()
        sources.clear()
        alphas.clear()
        recolourable = true
    }

    companion object {
        /** A corner whose colour is mixed from two, as where a triangle is cut at the near plane. */
        const val MIXED = Int.MIN_VALUE
        private const val INITIAL_CORNERS = 4096
    }
}

/** The colour [fraction] of the way from [from] to [to], channel by channel, alpha included. */
internal fun mix(from: Int, to: Int, fraction: Double): Int {
    var mixed = 0
    for (shift in 0 until Int.SIZE_BITS step Byte.SIZE_BITS) {
        val a = (from ushr shift) and MAX_CHANNEL
        val b = (to ushr shift) and MAX_CHANNEL
        mixed = mixed or ((a + (b - a) * fraction).toInt().coerceIn(0, MAX_CHANNEL) shl shift)
    }
    return mixed
}

/** [argb] with its alpha set to [alpha], 0 to 1. */
internal fun withAlpha(argb: Int, alpha: Double): Int {
    val channel = (alpha * MAX_CHANNEL).toInt().coerceIn(0, MAX_CHANNEL)
    return (argb and RGB) or (channel shl ALPHA_SHIFT)
}

/** The length of the vector ([x], [y]). */
internal fun lengthOf(x: Float, y: Float): Float = sqrt(x * x + y * y)

private const val MAX_CHANNEL = 255
private const val OPAQUE = 0xFF
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val RGB = 0xFFFFFF
