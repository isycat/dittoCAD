// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import dittocad.ui.frame
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Picking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.math.roundToInt

internal const val SHADING_CHECK = "shading"

/**
 * `shading`: a new document's box, framed as opened, is drawn shaded, with no white edges and its long edges dark and
 * whole ([checkShading]). Framed again and looked at from [ZOOMED_OUT] times as far off, it says how many of the edges
 * the box hides are drawn through the faces in front of them, at each distance, for the reports on zooming out.
 */
internal fun UiRun.shading(): String {
    boxDocument()
    val shading = shadingOf(zoomedOut(1.0))
    println("UI check: $name: $SHADING_CHECK: $shading")
    ZOOMED_OUT.forEach { factor ->
        val (through, of) = hiddenEdgesShown(zoomedOut(factor))
        println(
            "UI check: $name: $SHADING_CHECK: %.0f times as far off, %.1f%% of %d hidden edge points drawn through".format(
                factor,
                through * PERCENT,
                of,
            ),
        )
    }
    checkShading(shading, LEAST_LIT)
    return ", drew a box shaded with its edges dark and whole"
}

/** The window with the whole model framed, then the camera [factor] times as far off, once frames have drawn it. */
private fun UiRun.zoomedOut(factor: Double): Image {
    step("framing the model, $factor times as far off") {
        val view = workspace.front?.view ?: fail("$name: no part shown")
        view.frame()
        view.camera = view.camera.copy(distance = view.camera.distance * factor)
    }
    repeat(SETTLE_FRAMES - 1) {
        frame("the frame $factor times as far off")
        Thread.sleep(SETTLE_MILLIS)
    }
    return frame("the frame $factor times as far off")
}

private val ZOOMED_OUT = listOf(1.0, 3.0, 9.0, 27.0)
private const val SETTLE_FRAMES = 40
private const val SETTLE_MILLIS = 16L

/**
 * The share of the model's pixels that must be lit above near black ([LIT]). The default material's box, seen as first
 * shown, has two groups: its faces turned from the light at 25 to 49, the lit ones at 100 to 149, and under 1% darker,
 * its edges. A model drawn unshaded or black puts most of its pixels under [LIT].
 */
private const val LEAST_LIT = 0.8

/**
 * What the model as first shown looks like where it is drawn: [lit], the share of its pixels lit above black, which a
 * model drawn unshaded or in a ghost's style loses; [white], the share in near white, which edges drawn white over dark
 * faces make; and [edgeCover], the share of points along long edges where the view shows them, beside a face light enough
 * for the dark edge colour to show, that have a dark pixel within a pixel of them: one an edge broken into dashes, or
 * drawn in another colour, falls short of.
 */
internal data class Shading(
    val lit: Double,
    val white: Double,
    val edgeCover: Double,
    val edgePoints: Int,
    val pixels: Int,
    val bands: List<Double> = emptyList(),
) {
    override fun toString() = "lit %.1f%%, white %.2f%%, dark along edges %.1f%% of %d points, %d model pixels".format(
        lit * PERCENT,
        white * PERCENT,
        edgeCover * PERCENT,
        edgePoints,
        pixels,
    ) + bands.zip(BANDS.zipWithNext()).joinToString(prefix = "; by brightness ", transform = { (share, band) ->
        "%d-%d: %.1f%%".format(band.first, band.second - 1, share * PERCENT)
    })
}

/** How [image], the window as the model was first shown, draws the model: see [Shading]. */
internal fun UiRun.shadingOf(image: Image): Shading {
    val bounds = modelViewBounds()
    val session = workspace.front ?: fail("$name: no part shown")
    val pixels = Bitmap.makeFromImage(image)
    val (width, height) = bounds.width.toInt() to bounds.height.toInt()
    fun at(x: Int, y: Int) = pixels.getColor((bounds.left + x).roundToInt(), (bounds.top + y).roundToInt())
    return step("measuring the model's shading and edges") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        val model = (0 until height step GRID).flatMap { y ->
            (0 until width step GRID).filter { x ->
                picking.hitAt(camera.ray(x + HALF, y + HALF, width, height)) != null
            }.map { x -> x to y }
        }
        val colours = model.map { (x, y) -> at(x, y) }
        val lit = colours.count { luminance(it) >= LIT }.toDouble() / colours.size.coerceAtLeast(1)
        val white = colours.count(::nearWhite).toDouble() / colours.size.coerceAtLeast(1)
        // Each edge where it is drawn, its volume read through its placement.
        val along = session.view.drawing.scene.bodies.flatMap { body -> body.body.edges.map { it to body } }.flatMap { (edge, body) ->
            val ends = listOf(edge.startVertex.position, edge.endVertex.position).map {
                camera.project(body.placed(it), width, height)?.pixel
            }
            if (ends.any { it == null } || ends[0]!!.distanceTo(ends[1]!!) < LONG) return@flatMap emptyList()
            // Points along the edge as drawn, curved or straight, each where the view shows it, clear of its ends.
            (1 until SAMPLES).mapNotNull { i ->
                val u = END_CLEAR + (1 - 2 * END_CLEAR) * i / SAMPLES
                val point = body.placed(edge.curve.point(edge.start + (edge.end - edge.start) * u))
                val next = body.placed(edge.curve.point(edge.start + (edge.end - edge.start) * (u + NUDGE)))
                if (!seen(picking, camera, point)) return@mapNotNull null
                val (here, ahead) = listOf(point, next).map { camera.project(it, width, height)?.pixel ?: return@mapNotNull null }
                val run = here.distanceTo(ahead).takeIf { it > 0 } ?: return@mapNotNull null
                val (dx, dy) = (ahead.x - here.x) / run to (ahead.y - here.y) / run
                val (px, py) = here.x.roundToInt() to here.y.roundToInt()
                if (px !in BESIDE until width - BESIDE || py !in BESIDE until height - BESIDE) return@mapNotNull null
                // A face light enough beside it for the dark edge colour to show against.
                val sides = listOf(1, -1).map { s -> at((px - dy * s * BESIDE).roundToInt(), (py + dx * s * BESIDE).roundToInt()) }
                if (sides.none { luminance(it) >= BESIDE_LIGHT }) return@mapNotNull null
                (-1..1).any { ox -> (-1..1).any { oy -> luminance(at(px + ox, py + oy)) <= DARK } }
            }
        }
        // How the model's pixels spread by brightness: a face each in a band, as a box shows three.
        val bands = BANDS.zipWithNext().map { (low, high) ->
            colours.count { luminance(it) in low until high }.toDouble() / colours.size.coerceAtLeast(1)
        }
        Shading(lit, white, along.count { it }.toDouble() / along.size.coerceAtLeast(1), along.size, model.size, bands)
    }
}

/** Fails the check where [shading] is not as a model is drawn: lit, no white edges, edges dark and whole. */
internal fun UiRun.checkShading(shading: Shading, least: Double) {
    val wrong = listOfNotNull(
        "only %.1f%% of it is lit, under %.1f%%".format(shading.lit * PERCENT, least * PERCENT).takeIf { shading.lit < least },
        "%.2f%% of it is near white, as edges drawn white make".format(shading.white * PERCENT).takeIf { shading.white > MOST_WHITE },
        "its straight edges are dark at only %.1f%% of %d points along them, not drawn whole in the edge colour"
            .format(shading.edgeCover * PERCENT, shading.edgePoints)
            .takeIf { shading.edgePoints >= FEWEST_POINTS && shading.edgeCover < LEAST_COVER },
    )
    if (wrong.isNotEmpty()) fail("$name: the model is not drawn as it should be: ${wrong.joinToString("; ")} ($shading)")
}

private fun luminance(argb: Int): Int = (channels(argb).zip(WEIGHTS) { channel, weight -> channel * weight }.sum()).roundToInt()

/** [argb]'s red, green and blue, each 0 to 255. */
private fun channels(argb: Int): List<Int> = listOf(RED_AT, GREEN_AT, 0).map { argb shr it and CHANNEL }

private fun nearWhite(argb: Int): Boolean {
    val channels = channels(argb)
    return channels.min() >= WHITE && channels.max() - channels.min() <= GREY_SPREAD
}

private const val GRID = 4

/** The brightness bands the model's pixels are counted in, 0 to 255. */
private val BANDS = listOf(0, 25, 50, 75, 100, 150, 256)
private const val HALF = 0.5
private const val LIT = 25
private const val WHITE = 215
private const val GREY_SPREAD = 20
private const val LONG = 60.0
private const val SAMPLES = 40
private const val NUDGE = 1e-3
private const val END_CLEAR = 0.15
private const val BESIDE = 4
private const val BESIDE_LIGHT = 90
private const val DARK = 45
private val WEIGHTS = listOf(0.299, 0.587, 0.114)
private const val RED_AT = 16
private const val GREEN_AT = 8
private const val CHANNEL = 0xFF
private const val MOST_WHITE = 0.005
private const val FEWEST_POINTS = 40
private const val LEAST_COVER = 0.85

/**
 * Of points along edges the view hides, behind faces nearer the eye, the share drawn through those faces: a dark pixel
 * within a pixel of the point where the face round it, [BESIDE] pixels off every way, is light, and no edge the view
 * shows passes within [CLEAR] pixels. Measured on [image], the window as it is drawn now.
 */
internal fun UiRun.hiddenEdgesShown(image: Image): Pair<Double, Int> {
    val bounds = modelViewBounds()
    val session = workspace.front ?: fail("$name: no part shown")
    val pixels = Bitmap.makeFromImage(image)
    val (width, height) = bounds.width.toInt() to bounds.height.toInt()
    fun at(x: Int, y: Int) = pixels.getColor((bounds.left + x).roundToInt(), (bounds.top + y).roundToInt())
    return step("measuring edges drawn through the faces in front of them") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        val points = session.view.drawing.scene.bodies.flatMap { body -> body.body.edges.map { it to body } }.flatMap { (edge, body) ->
            (0..SAMPLES).mapNotNull { i ->
                val point = body.placed(edge.curve.point(edge.start + (edge.end - edge.start) * i / SAMPLES))
                camera.project(point, width, height)?.pixel?.let {
                    seen(picking, camera, point) to (it.x.roundToInt() to it.y.roundToInt())
                }
            }
        }
        val shown = points.filter { it.first }.map { it.second }.toSet()
        val near = HashSet<Pair<Int, Int>>().apply {
            for ((x, y) in shown) for (ox in -CLEAR..CLEAR) for (oy in -CLEAR..CLEAR) add(x + ox to y + oy)
        }
        val hidden = points.filter { !it.first }.map { it.second }.distinct().filter { (x, y) ->
            x in BESIDE until width - BESIDE && y in BESIDE until height - BESIDE && (x to y) !in near &&
                listOf(-BESIDE to 0, BESIDE to 0, 0 to -BESIDE, 0 to BESIDE).all { (ox, oy) ->
                    luminance(at(x + ox, y + oy)) >= BESIDE_LIGHT
                }
        }
        val through = hidden.count { (x, y) -> (-1..1).any { ox -> (-1..1).any { oy -> luminance(at(x + ox, y + oy)) <= DARK } } }
        through.toDouble() / hidden.size.coerceAtLeast(1) to hidden.size
    }
}

private const val CLEAR = 3
