package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Painted
import dittocad.viewport.Projector
import dittocad.viewport.Scene
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.VertexMode
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.jetbrains.skia.BlendMode as SkiaBlend

/**
 * What a press held still on the model reaches: everything under it that may be picked, listed at [at] on the screen,
 * and the one the list points at.
 */
class Through(val at: Offset, val picks: List<Pick>) {
    var pointed: Pick? by mutableStateOf(null)
}

/**
 * Everything under a press held still (owner report 286), listed where it was held: vertices and edges within reach,
 * construction geometry, then every face, nearest first, each named so no two rows read the same. Pointing at one lights
 * it on the model, over whatever is in front of it; a click picks it, Shift adding it; Escape or a click elsewhere
 * closes the list.
 */
@Composable
fun ThroughList(session: Session, through: Through) {
    fun close() {
        session.view.through = null
        session.view.pointing = null
    }
    val names = distinct(through.picks.map { describe(session, selectionOf(it)).orEmpty() })
    Box(Modifier.offset { IntOffset(through.at.x.roundToInt(), through.at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = ::close) {
            ClosesOnEscape(::close)
            through.picks.forEachIndexed { index, pick ->
                val stands = selectionOf(pick)
                var adding by remember { mutableStateOf(false) }
                MenuRow(
                    names[index],
                    onClick = {
                        session.view.select(pick, adding)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:$index").pointerInput(pick) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Enter -> {
                                        through.pointed = pick
                                        session.view.pointing = stands
                                    }
                                    PointerEventType.Exit -> if (through.pointed == pick) {
                                        through.pointed = null
                                        session.view.pointing = null
                                    }
                                    PointerEventType.Press -> adding = event.keyboardModifiers.isShiftPressed
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/** What picking [pick] selects. */
internal fun selectionOf(pick: Pick): Selection = when (pick) {
    is Pick.OnFace -> Selection.Faces(listOf(pick.key))
    is Pick.OnEdge -> Selection.Edges(listOf(pick.key))
    is Pick.OnVertex -> Selection.Vertices(listOf(pick.key))
    is Pick.OnDatum -> Selection.Feature(pick.feature)
}

/** [names] with each that more than one row shares numbered in order, so no two read the same. */
internal fun distinct(names: List<String>): List<String> {
    val counts = names.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return names.map { name ->
        if (counts.getValue(name) > 1) "$name ${(seen.getOrElse(name) { 0 } + 1).also { seen[name] = it }}" else name
    }
}

/**
 * What the viewport draws over the painted view where it is hidden: what is selected, where the view menu shows the
 * selection through, which it does at first; and, more strongly, the face pointed at in the list of faces under a held
 * press. A tool volume is see-through already, and is left out.
 */
@Composable
internal fun hiddenDrawings(session: Session, shown: Scene): List<HiddenDrawing> {
    val colour = MaterialTheme.colorScheme.primary
    val selected = highlightedFaces(session, session.view.selection).filterNot { session.view.drawing.seeThrough(it.body) }
        .takeIf { session.view.selectionThrough }.orEmpty()
    val pointed = (session.view.through?.pointed as? Pick.OnFace)?.key
    val seeThrough = session.view.drawing::seeThrough
    val forSelected = remember(selected, shown) { selected.takeIf { it.isNotEmpty() }?.let { HiddenFaces(shown, it, seeThrough) } }
    val forPointed = remember(pointed, shown) { pointed?.let { HiddenFaces(shown, listOf(it), seeThrough) } }
    return listOfNotNull(
        forSelected?.let { HiddenDrawing(it, colour, Strength(SELECTED_BEHIND, SELECTED_STRIPE)) },
        forPointed?.let { HiddenDrawing(it, colour, Strength(POINTED_BEHIND, POINTED_STRIPE)) },
    )
}

/**
 * The same as [hiddenDrawings], as layers for the GPU to draw: what is selected, then the face pointed at in the list,
 * each with its colour, strength and stripes in pixels.
 */
@Composable
internal fun hiddenLayers(session: Session): List<HiddenLayer> {
    val colour = MaterialTheme.colorScheme.primary.toArgb()
    val (gap, width) = with(LocalDensity.current) { STRIPE_GAP.toPx() to STRIPE_WIDTH.toPx() }
    val selected = highlightedFaces(session, session.view.selection).filterNot { session.view.drawing.seeThrough(it.body) }
        .takeIf { session.view.selectionThrough }.orEmpty()
    val pointed = (session.view.through?.pointed as? Pick.OnFace)?.key?.takeUnless { session.view.drawing.seeThrough(it.body) }
    return listOfNotNull(
        selected.takeIf { it.isNotEmpty() }?.let { HiddenLayer(it, colour, SELECTED_BEHIND, SELECTED_STRIPE, gap, width) },
        pointed?.let { HiddenLayer(listOf(it), colour, POINTED_BEHIND, POINTED_STRIPE, gap, width) },
    )
}

/** [faces] drawn where they are hidden, in [colour], as strongly as [strength] says. */
internal class HiddenDrawing(private val faces: HiddenFaces, private val colour: Color, private val strength: Strength) {
    /** Draws them over [painted], the view [camera] shows, painted into this drawing. */
    fun draw(scope: DrawScope, camera: Camera, painted: Painted) = faces.draw(scope, camera, painted, colour, strength)
}

/** How strongly hidden faces are drawn: the fill [behind] the stripes, and the [stripe] over it. */
internal class Strength(val behind: Float, val stripe: Float)

/** The meshes of [faces] as [scene] draws them. */
private fun meshesOf(scene: Scene, faces: List<FaceKey>): List<FaceMesh> = faces.mapNotNull { face ->
    scene.meshOf(face)
}

/**
 * [faces] of [scene] drawn over the painted view only where they are hidden: filled faintly and striped wherever a face
 * not among them is what is seen in front of them, or they face away; nothing where one of them is what is seen. So a
 * volume selected whole is striped only where something else hides it, never over itself, and stripes mean hidden and
 * nothing else. Their triangles are taken once and projected afresh each frame; what is seen comes from the painted
 * frame itself, each of its triangles drawn again, in order, white where it is one of them and clear elsewhere, each
 * replacing what is under it, so the last over a pixel, the one seen there, says. A body [seeThrough] says is painted
 * see-through, a tool volume, hides nothing. Each is one call to the GPU.
 */
internal class HiddenFaces(scene: Scene, faces: List<FaceKey>, seeThrough: (String) -> Boolean) {
    private val meshes = meshesOf(scene, faces)

    // Every mesh's points, and each triangle as three of them.
    private val points: List<Vec3> = meshes.flatMap { it.positions }
    private val corners: IntArray = meshes.runningFold(0) { start, mesh -> start + mesh.positions.size }.let { starts ->
        meshes.indices.flatMap { m -> meshes[m].triangles.map { it + starts[m] } }.toIntArray()
    }

    /** Which face ids of the scene are of [faces], by id. */
    val ids: BooleanArray = BooleanArray(scene.faces.size + 1).also { picked -> faces.forEach { picked[scene.idOf(it)] = true } }

    /** Which face ids of the scene are of a body painted see-through, which hides nothing. */
    private val clear: BooleanArray = BooleanArray(scene.faces.size + 1) { id -> id > 0 && seeThrough(scene.faces[id - 1].body) }

    private val pixels = FloatArray(points.size * 2)
    private val seen = BooleanArray(points.size)
    private val placed = FloatArray(corners.size * 2)
    private val white = IntArray(corners.size) { WHITE }
    private val stripes = Paint().apply { blendMode = SkiaBlend.SRC }
    private val erase = Paint().apply { blendMode = SkiaBlend.DST_OUT }
    private val replace = Paint().apply { blendMode = SkiaBlend.SRC }
    private var shader: Pair<List<Any>, Shader>? = null

    fun draw(scope: DrawScope, camera: Camera, painted: Painted, colour: Color, strength: Strength) = with(scope) {
        val projector = Projector(camera, size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        for (point in points.indices) seen[point] = projector.projectInto(points[point], pixels, 2 * point)
        var count = 0
        for (first in corners.indices step CORNERS) {
            if ((0 until CORNERS).any { !seen[corners[first + it]] }) continue
            for (corner in 0 until CORNERS) {
                val point = corners[first + corner]
                placed[count++] = pixels[2 * point]
                placed[count++] = pixels[2 * point + 1]
            }
        }
        if (count == 0) return@with
        // Nothing outside the box round the faces on the screen can hide them, and nothing needs drawing there.
        val box = ScreenBox.round(placed, count)
        val mask = seenMask(painted, ids, clear, box)
        // Where nothing else is painted over them, all of them is seen: a closed volume's back lies behind its front.
        if (!mask.covered) return@with
        val drawn = if (count == placed.size) placed else placed.copyOf(count)
        val whites = if (count == placed.size) white else white.copyOf(count / 2)
        val bounds = Rect.makeLTRB(box.left, box.top, box.right, box.bottom)
        // Each corner carries its colour, and the stripes their place on the screen: the GPU draws no triangles given
        // neither, which only the CPU's drawing fills with the paint.
        drawIntoCanvas { canvas ->
            val skia = canvas.skiaCanvas
            skia.saveLayer(bounds, null)
            stripes.shader = stripesOf(colour, strength, STRIPE_GAP.toPx(), STRIPE_WIDTH.toPx())
            skia.drawVertices(VertexMode.TRIANGLES, drawn, whites, drawn, null, SkiaBlend.SRC, stripes)
            // Taken away again wherever one of the faces is what is seen.
            if (mask.where.isNotEmpty()) {
                skia.saveLayer(bounds, erase)
                skia.drawVertices(VertexMode.TRIANGLES, mask.where, mask.colours, null, null, SkiaBlend.DST, replace)
                skia.restore()
            }
            skia.restore()
        }
    }

    /**
     * Slanted stripes [gap] pixels apart across the screen, [width] pixels wide, over a fainter fill: the stripes as the
     * fill with a stripe laid over it, each edge softened over a pixel. Made again only when what makes them changes.
     */
    private fun stripesOf(colour: Color, strength: Strength, gap: Float, width: Float): Shader {
        val key = listOf(colour, strength.behind, strength.stripe, gap, width)
        shader?.takeIf { it.first == key }?.let { return it.second }
        // Square across the stripes, which run down and to the right, one gap along the screen is this far.
        val period = gap / SQRT_2
        val share = (width / period).coerceIn(0f, 1f)
        val soft = (1f / period).coerceAtMost((1f - share) / 2)
        val between = Color4f(colour.copy(alpha = strength.behind).toArgb())
        val stripe = Color4f(colour.copy(alpha = strength.stripe + strength.behind * (1 - strength.stripe)).toArgb())
        val colours = Gradient.Colors(
            arrayOf(stripe, stripe, between, between, stripe),
            floatArrayOf(0f, share, share + soft, 1f - soft, 1f),
            FilterTileMode.REPEAT,
        )
        val made = Shader.makeLinearGradient(0f, 0f, gap / 2, -gap / 2, Gradient(colours, Gradient.Interpolation()))
        shader = key to made
        return made
    }
}

/** A box on the screen, in pixels: [left] to [right] across, [top] to [bottom] down. */
internal class ScreenBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** Whether the box round the triangle whose corners start at [from] in [positions] reaches into this one. */
    fun meets(positions: FloatArray, from: Int): Boolean {
        fun x(corner: Int) = positions[from + 2 * corner]
        fun y(corner: Int) = positions[from + 2 * corner + 1]
        return maxOf(x(0), x(1), x(2)) >= left && minOf(x(0), x(1), x(2)) <= right &&
            maxOf(y(0), y(1), y(2)) >= top && minOf(y(0), y(1), y(2)) <= bottom
    }

    companion object {
        /** The box round the first [count] numbers of [positions], x then y. */
        fun round(positions: FloatArray, count: Int): ScreenBox {
            var (left, top, right, bottom) = listOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (at in 0 until count step 2) {
                left = minOf(left, positions[at])
                right = maxOf(right, positions[at])
                top = minOf(top, positions[at + 1])
                bottom = maxOf(bottom, positions[at + 1])
            }
            return ScreenBox(left, top, right, bottom)
        }
    }
}

/**
 * The faces' triangles of [painted], in its order, with each corner white where its face is one [ids] marks and clear
 * elsewhere: drawn each over the last, what remains white is where one of those faces is what is seen. Edges' strokes
 * are left out, so a face's own outline does not hide it, and so are construction planes' see-through sheets and the
 * faces [clear] marks, a tool volume's, painted see-through over what it acts on. So are the triangles painted before
 * the first of those faces', which cover none of them, and those off [box], the box round those faces on the screen.
 */
internal fun seenMask(painted: Painted, ids: BooleanArray, clear: BooleanArray, box: ScreenBox): SeenMask {
    val faces = painted.faces
    // None of them painted, all turned away, nothing shows them: all of them is hidden.
    val first = faces.indexOfFirst { it in 1 until ids.size && ids[it] }.takeIf { it >= 0 }
        ?: return SeenMask(FloatArray(0), IntArray(0), true)
    fun kept(triangle: Int): Boolean {
        val face = faces[triangle]
        // A stroke, a construction plane's sheet past the scene's faces, or a see-through tool: none hides the selection.
        return face != 0 && face < ids.size && !clear[face] && box.meets(painted.positions, triangle * CORNERS * 2)
    }
    val triangles = (first until faces.size).count(::kept)
    val where = FloatArray(triangles * CORNERS * 2)
    val colours = IntArray(triangles * CORNERS)
    var at = 0
    var covered = false
    for (triangle in first until faces.size) {
        if (!kept(triangle)) continue
        val picked = ids[faces[triangle]]
        covered = covered || !picked
        painted.positions.copyInto(where, at * 2, triangle * CORNERS * 2, (triangle + 1) * CORNERS * 2)
        colours.fill(if (picked) WHITE else CLEAR, at, at + CORNERS)
        at += CORNERS
    }
    return SeenMask(where, colours, covered)
}

/**
 * A seen mask: its triangles' corners [where] and [colours], and whether the picked faces are [covered] anywhere: by
 * another face, or not painted at all.
 */
internal class SeenMask(val where: FloatArray, val colours: IntArray, val covered: Boolean)

/** Marks each entry of the list of faces under a held press, by its place in the list, nearest first. */
const val THROUGH = "through"

private const val CORNERS = 3
private const val WHITE = -1
private const val CLEAR = 0
private val SQRT_2 = sqrt(2f)

// The face pointed at in the list under a held press: plain to see.
private const val POINTED_BEHIND = 0.15f
private const val POINTED_STRIPE = 0.6f

// The selection through what is in front of it: fainter than a face pointed at in the list.
private const val SELECTED_BEHIND = 0.08f
private const val SELECTED_STRIPE = 0.3f
private val STRIPE_GAP = 7.dp
private val STRIPE_WIDTH = 2.dp
