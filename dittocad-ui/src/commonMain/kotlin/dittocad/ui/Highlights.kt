package dittocad.ui

import androidx.compose.material3.ColorScheme
import dittocad.kernel.topology.FaceName
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.Rgb
import dittocad.viewport.Scene

/** The faces marked over their shading: those picked, those pointed at, and those failures name. */
internal class Highlights(val picked: List<FaceKey>, val pointed: List<FaceKey>, val failed: Set<FaceName>, val whole: Boolean)

/**
 * The marks over each face id: the faces out of [reach] while an element is edited in place faded into the background,
 * the faces a failure names in the error colour, the picked faces in [HIGHLIGHT], those pointed at more lightly, every
 * other face unmarked; the faces of a body [seeThrough] says is, a tool volume, painted see-through; and the last good
 * result drawn beside a failure faded and see-through.
 */
internal fun marksOf(
    scene: Scene,
    highlights: Highlights,
    reach: (FaceKey) -> Boolean,
    colors: ColorScheme,
    seeThrough: (String) -> Boolean,
): List<Mark?> {
    val accent = colors.primary.toRgb()
    val faded = Mark(colors.background.toRgb(), FADED)
    val failure = Mark(colors.error.toRgb(), FAILED)
    val gone = Mark(colors.background.toRgb(), FADED, opacity = LAST_GOOD)
    // Which faces are picked and pointed at, by id, in flat arrays: asked of every face, they box no number.
    val pickedIds = BooleanArray(scene.faceCount + 1).also { ids -> highlights.picked.forEach { ids[scene.idOf(it)] = true } }
    val pointedIds = BooleanArray(scene.faceCount + 1).also { ids -> highlights.pointed.forEach { ids[scene.idOf(it)] = true } }
    // Asked once a body, not once a face.
    val clear = scene.bodies.mapNotNullTo(HashSet()) { body -> body.id.takeIf(seeThrough) }
    val pickedMark = Mark(HIGHLIGHT, if (highlights.whole) WHOLE else PICKED, edgeWeight = PICKED_EDGES)
    val pointedMark = Mark(HIGHLIGHT, HOVERED, edgeWeight = HOVERED_EDGES)
    val both = Mark(HIGHLIGHT, if (highlights.whole) WHOLE_AND_HOVERED else PICKED_AND_HOVERED, edgeWeight = PICKED_EDGES)
    val failing = highlights.failed.isNotEmpty()
    val marks = MutableList(scene.faceCount + 1) { id ->
        val face = if (id == 0) null else scene.faces[id - 1]
        when {
            face == null -> null
            lastGood(face.body) -> gone
            pickedIds[id] && pointedIds[id] -> both
            pickedIds[id] -> pickedMark
            pointedIds[id] -> pointedMark
            !reach(face) -> faded
            failing && face.face.name in highlights.failed -> failure
            else -> null
        }
    }
    if (clear.isNotEmpty()) seeThroughIn(scene, clear, marks, accent)
    return marks
}

/**
 * The faces of the bodies in [clear] made see-through in [marks]. A body is asked once for its run of faces, which stand
 * together: never a set looked up once a face.
 */
private fun seeThroughIn(scene: Scene, clear: Set<String>, marks: MutableList<Mark?>, accent: Rgb) {
    var body: String? = null
    var seeThrough = false
    for (id in 1 until marks.size) {
        val face = scene.faces[id - 1]
        if (face.body != body) {
            body = face.body
            seeThrough = face.body in clear
        }
        if (seeThrough) marks[id] = (marks[id] ?: Mark(accent, 0.0)).copy(opacity = SEE_THROUGH)
    }
}

// What is picked and pointed at: a light violet of the accent's family, lighter than the default body colour (#7AA2D2)
// and of another hue, so a lit face stands out from its neighbours. Its edges are marked more than its fill, from near
// black towards the violet, and stay darker than the fill, so its outline still shows over its own lit face.
private val HIGHLIGHT = Rgb(0xD4, 0xBB, 0xFF)
private const val PICKED = 0.6
private const val HOVERED = 0.35
private const val PICKED_AND_HOVERED = 0.72
private const val PICKED_EDGES = 0.65
private const val HOVERED_EDGES = 0.5

// A volume, element or part picked whole: lightly, so it reads shaded as it is.
private const val WHOLE = 0.3
private const val WHOLE_AND_HOVERED = 0.45
private const val FADED = 0.68

// How much of what is behind a tool volume it hides: shaded as the model is, plainly there, the model seen through it.
private const val SEE_THROUGH = 0.42
private const val FAILED = 0.55

// How much of what is behind the last good result drawn beside a failure it hides: a trace of how it stood.
private const val LAST_GOOD = 0.3
