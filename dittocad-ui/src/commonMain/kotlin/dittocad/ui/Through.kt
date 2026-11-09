package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Projector
import dittocad.viewport.Scene
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Shader
import org.jetbrains.skia.VertexMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a press held still on the model reaches: every face under it, nearest first, listed at [at] on the screen. */
class Through(val at: Offset, val faces: List<FaceKey>)

/**
 * The faces under a press held still, listed where it was held, nearest first. Pointing at one lights it over whatever
 * is in front of it; a click picks it; Escape or a click elsewhere closes the list.
 */
@Composable
fun ThroughList(session: Session, through: Through) {
    fun close() {
        session.view.through = null
        session.view.pointing = null
    }
    Box(Modifier.offset { IntOffset(through.at.x.roundToInt(), through.at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = ::close) {
            through.faces.forEachIndexed { index, face ->
                val stands = Selection.Faces(listOf(face))
                MenuRow(
                    describe(session, stands).orEmpty(),
                    onClick = {
                        session.view.select(face)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:$index").pointerInput(face) {
                        awaitPointerEventScope {
                            while (true) {
                                when (awaitPointerEvent().type) {
                                    PointerEventType.Enter -> session.view.pointing = stands
                                    PointerEventType.Exit -> if (session.view.pointing == stands) session.view.pointing = null
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/**
 * The face pointed at in the list of faces under a held press, drawn over everything in front of it as [camera] shows
 * it: filled in the accent where it faces the viewer, striped where it faces away.
 */
@Composable
fun ThroughHighlight(session: Session, camera: Camera) {
    if (session.view.through == null) return
    val face = (session.view.pointing as? Selection.Faces)?.faces?.singleOrNull() ?: return
    val colour = MaterialTheme.colorScheme.primary
    val shown = session.view.shown
    val overlay = remember(face, shown) { Overlay(meshesOf(shown, listOf(face))) }
    Canvas(Modifier.fillMaxSize()) { overlay.draw(this, camera, colour, Strength(FILL, BEHIND_FILL, STRIPE)) }
}

/**
 * What is selected, drawn faintly over whatever is in front of it, as [camera] shows it in a [width] by [height]
 * image: filled where it faces the viewer, striped where it faces away; where the view menu shows the selection
 * through, which it does at first.
 */
@Composable
fun SelectionThrough(session: Session, camera: Camera, width: Int, height: Int) {
    if (!session.view.selectionThrough) return
    // A tool volume is see-through already.
    val faces = highlightedFaces(session, session.view.selection).filterNot { session.view.drawing.seeThrough(it.body) }
    if (faces.isEmpty() || width <= 0 || height <= 0) return
    val colour = MaterialTheme.colorScheme.primary
    val shown = session.view.shown
    val overlay = remember(faces, shown) { Overlay(meshesOf(shown, faces)) }
    Canvas(Modifier.fillMaxSize()) { overlay.draw(this, camera, colour, Strength(SELECTED_FILL, SELECTED_BEHIND, SELECTED_STRIPE)) }
}

/** How strongly faces are drawn over everything: the [fill] of one facing the viewer; of one facing away, [behind] and its [stripe]. */
private class Strength(val fill: Float, val behind: Float, val stripe: Float)

/** The meshes of [faces] as [scene] draws them. */
private fun meshesOf(scene: Scene, faces: List<FaceKey>): List<FaceMesh> = faces.mapNotNull { face ->
    scene.bodies.firstOrNull { it.id == face.body }?.mesh?.faces?.firstOrNull { it.face == face.face }
}

/**
 * Faces drawn over everything, their triangles taken once from [meshes] and projected afresh each frame: filled where
 * they face the viewer, else striped. Each triangle goes by its own facing, so a curved face, a cylinder's side, shows
 * its near half filled and its far half striped rather than the two cancelling out. Each kind is one call to the GPU:
 * triangles with no outline to smooth and nothing to clip, which a path of them would need every frame.
 */
private class Overlay(meshes: List<FaceMesh>) {
    // Every mesh's points; each triangle as three of them, and the sum of its corners' normals.
    private val points: List<Vec3> = meshes.flatMap { it.positions }
    private val corners: IntArray
    private val normals: List<Vec3>

    init {
        val starts = meshes.runningFold(0) { start, mesh -> start + mesh.positions.size }
        corners = meshes.indices.flatMap { m -> meshes[m].triangles.map { it + starts[m] } }.toIntArray()
        val meshNormals = meshes.flatMap { it.normals }
        normals = (corners.indices step CORNERS).map { t ->
            meshNormals[corners[t]] + meshNormals[corners[t + 1]] + meshNormals[corners[t + 2]]
        }
    }

    private val pixels = FloatArray(points.size * 2)
    private val seen = BooleanArray(points.size)
    private val towards = FloatArray(corners.size * 2)
    private val away = FloatArray(corners.size * 2)
    private val paint = Paint()
    private var stripes: Pair<List<Any>, Shader>? = null

    fun draw(scope: DrawScope, camera: Camera, colour: Color, strength: Strength) = with(scope) {
        val projector = Projector(camera, size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        for (point in points.indices) seen[point] = projector.projectInto(points[point], pixels, 2 * point)
        val facing = camera.facing
        var near = 0
        var far = 0
        for (triangle in normals.indices) {
            val first = triangle * CORNERS
            if ((0 until CORNERS).any { !seen[corners[first + it]] }) continue
            if ((normals[triangle] dot facing) < 0) far = put(away, far, first) else near = put(towards, near, first)
        }
        // Each corner carries its colour, and the stripes their place on the screen: the GPU draws no triangles given
        // neither, which only the CPU's drawing fills with the paint.
        drawIntoCanvas { canvas ->
            if (near > 0) {
                val colours = IntArray(near / 2) { colour.copy(alpha = strength.fill).toArgb() }
                canvas.skiaCanvas.drawVertices(VertexMode.TRIANGLES, towards.copyOf(near), colours, null, null, BlendMode.DST, paint)
            }
            if (far > 0) {
                val placed = away.copyOf(far)
                paint.shader = stripesOf(colour, strength, STRIPE_GAP.toPx(), STRIPE_WIDTH.toPx())
                val white = IntArray(far / 2) { WHITE }
                canvas.skiaCanvas.drawVertices(VertexMode.TRIANGLES, placed, white, placed, null, BlendMode.SRC, paint)
                paint.shader = null
            }
        }
    }

    /** Puts the pixels of the triangle whose corners start at [first] into [into] from [at]; where the next goes. */
    private fun put(into: FloatArray, at: Int, first: Int): Int {
        for (corner in 0 until CORNERS) {
            val point = corners[first + corner]
            into[at + 2 * corner] = pixels[2 * point]
            into[at + 2 * corner + 1] = pixels[2 * point + 1]
        }
        return at + 2 * CORNERS
    }

    /**
     * Slanted stripes [gap] pixels apart across the screen, [width] pixels wide, over a fainter fill: the stripes as the
     * fill with a stripe laid over it, each edge softened over a pixel. Made again only when what makes them changes.
     */
    private fun stripesOf(colour: Color, strength: Strength, gap: Float, width: Float): Shader {
        val key = listOf(colour, strength.behind, strength.stripe, gap, width)
        stripes?.takeIf { it.first == key }?.let { return it.second }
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
        val shader = Shader.makeLinearGradient(0f, 0f, gap / 2, -gap / 2, Gradient(colours, Gradient.Interpolation()))
        stripes = key to shader
        return shader
    }
}

/** Marks each entry of the list of faces under a held press, by its place in the list, nearest first. */
const val THROUGH = "through"

private const val CORNERS = 3
private const val WHITE = -1
private val SQRT_2 = sqrt(2f)

private const val FILL = 0.45f
private const val BEHIND_FILL = 0.12f
private const val STRIPE = 0.6f

// The selection through what is in front of it: fainter than a face pointed at in the list.
private const val SELECTED_FILL = 0.14f
private const val SELECTED_BEHIND = 0.06f
private const val SELECTED_STRIPE = 0.3f
private val STRIPE_GAP = 7.dp
private val STRIPE_WIDTH = 2.dp
