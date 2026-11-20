package dittocad.ui

import androidx.compose.material3.ColorScheme
import dittocad.kernel.topology.Face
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
    reach: PicksReach,
    colors: ColorScheme,
    seeThrough: (String) -> Boolean,
): List<Mark?> {
    val marking = Marking(scene, highlights, colors)
    val marks = RunMarks.Making(scene.faceCount + 1)
    // Body by body, its faces' ids in a run: what holds for a whole body asked once, a face named only where its reach
    // is asked of it alone, and a body all of whose faces are marked alike held as one run, not a mark a face (every
    // face of a large file's 642 parts named and marked one by one as each new result was drawn, 2026-11-19).
    var id = 0
    for (body in scene.bodies) {
        val clear = seeThrough(body.id)
        val reached = reach.ofBody(body.id)
        val old = lastGood(body.id)
        val faces = body.mesh.faces.size
        marks.body(id + 1, faces)
        // A body none of whose faces is lit or named by a failure, its reach the same for all of them, is marked whole
        // without a look at each face: a frame asks this of every body, and few have any face lit.
        val whole = reached?.let { marking.ofWhole(id + 1, id + faces, old, it) }
        if (whole != null) {
            marks.alike(if (clear) marking.seenThrough(whole.mark) else whole.mark)
            id += faces
            continue
        }
        for (face in body.mesh.faces) {
            id++
            val mark = marking.of(id, old, face.face, reached ?: reach.ofFace(FaceKey(body.id, face.face)))
            marks.face(if (clear) marking.seenThrough(mark) else mark)
        }
    }
    return marks.made()
}

/** How a face of [scene] is marked over its shading, as [highlights] light it, in [colors]. */
private class Marking(scene: Scene, private val highlights: Highlights, colors: ColorScheme) {
    private val faded = Mark(colors.background.toRgb(), FADED)
    private val failure = Mark(colors.error.toRgb(), FAILED)
    private val gone = Mark(colors.background.toRgb(), FADED, opacity = LAST_GOOD)
    private val lit = litMarks(highlights.whole)
    private val clear = Mark(colors.primary.toRgb(), 0.0)

    // Each mark made see-through once, not once a face.
    private val seen = HashMap<Mark?, Mark>()

    // Which faces are picked and pointed at, by id, in order: few, whatever the faces drawn, and asked of every face
    // without boxing its id, as a set of them did (the RC buggy's every face, a chamfer picked, 2026-11-19).
    private val picked = highlights.picked.map { scene.idOf(it) }.toIntArray().apply { sort() }
    private val pointed = highlights.pointed.map { scene.idOf(it) }.toIntArray().apply { sort() }

    /** The mark of face [face], of id [id], of the last good result where [old] says: faded where not [reached]. */
    fun of(id: Int, old: Boolean, face: Face, reached: Boolean): Mark? {
        val isPicked = picked.holds(id)
        val isPointed = pointed.holds(id)
        return when {
            old -> gone
            isPicked || isPointed -> lit[(if (isPicked) 1 else 0) + (if (isPointed) 2 else 0)]
            !reached -> faded
            face.name in highlights.failed -> failure
            else -> null
        }
    }

    /**
     * The mark of every face of ids [first] to [last], all of the last good result where [old] says, all [reached] or
     * none: null where any of them may be marked apart, lit, or reached and named by a failure.
     */
    fun ofWhole(first: Int, last: Int, old: Boolean, reached: Boolean): Whole? = when {
        old -> wholeGone
        picked.anyIn(first, last) || pointed.anyIn(first, last) -> null
        // Out of reach, faded whatever a failure names: the other parts while one is edited, its failure named or not.
        !reached -> wholeFaded
        highlights.failed.isNotEmpty() -> null
        else -> wholeClear
    }
    private val wholeGone = Whole(gone)
    private val wholeFaded = Whole(faded)
    private val wholeClear = Whole(null)

    /** One mark for all the faces of a body. */
    class Whole(val mark: Mark?)

    /** [mark] painted see-through, as a tool volume's faces are. */
    fun seenThrough(mark: Mark?): Mark = seen.getOrPut(mark) { (mark ?: clear).copy(opacity = SEE_THROUGH) }
}

/**
 * A mark or null for each face id, held in runs of ids: a run of faces marked alike, as every face of a part not edited
 * or of one shown whole is, holds one mark, and only a run whose faces are marked apart a mark each.
 */
internal class RunMarks private constructor(
    override val size: Int,
    private val starts: IntArray,
    private val alike: Array<Mark?>,
    private val apart: Array<Array<Mark?>?>,
) : AbstractList<Mark?>() {
    override fun get(index: Int): Mark? {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        // The last run starting at or before it.
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (starts[middle] <= index) low = middle else high = middle - 1
        }
        if (starts.isEmpty() || starts[low] > index) return null
        val faces = apart[low]
        return if (faces != null) faces[index - starts[low]] else alike[low]
    }

    /** Marks made a run at a time: [body] begins the next run of faces, [face] gives each its mark in order. */
    class Making(private val size: Int) {
        // Where each run starts, the first [runs] of them: grown as an array, no start boxed (the RC buggy's every body,
        // at each result taken in).
        private var starts = IntArray(RUNS)
        private var runs = 0
        private val alike = ArrayList<Mark?>()
        private val apart = ArrayList<Array<Mark?>?>()
        private var count = 0
        private var at = 0

        fun body(first: Int, faces: Int) {
            if (runs == starts.size) starts = starts.copyOf(runs * 2)
            starts[runs++] = first
            alike += null
            apart += null
            count = faces
            at = 0
        }

        /** Gives every face of the run begun last [mark]. */
        fun alike(mark: Mark?) {
            alike[runs - 1] = mark
            at = count
        }

        fun face(mark: Mark?) {
            val run = runs - 1
            when {
                at == 0 -> alike[run] = mark
                apart[run] == null && mark !== alike[run] -> apart[run] = arrayOfNulls<Mark>(count).also { marks ->
                    marks.fill(alike[run], 0, at)
                    marks[at] = mark
                }
                else -> apart[run]?.set(at, mark)
            }
            at++
        }

        // Whether run [run] is marked whole alike with the run before it.
        private fun likeBefore(run: Int) = apart[run] == null && apart[run - 1] == null && alike[run] === alike[run - 1]

        fun made(): RunMarks {
            // Runs next to each other marked alike as one.
            val keep = IntArray(runs)
            var kept = 0
            for (run in 0 until runs) {
                if (run == 0 || !likeBefore(run)) keep[kept++] = run
            }
            return RunMarks(
                size,
                IntArray(kept) { starts[keep[it]] },
                Array(kept) { alike[keep[it]] },
                Array(kept) { apart[keep[it]] },
            )
        }
    }
}

/** How many runs of marks there is room for at first. */
private const val RUNS = 64

/** The marks of a face lit, by its place here: 1 picked, 2 pointed at, 3 both; picked [whole] as a part or volume is. */
private fun litMarks(whole: Boolean): List<Mark?> = listOf(
    null,
    Mark(HIGHLIGHT, if (whole) WHOLE else PICKED, edgeWeight = PICKED_EDGES),
    Mark(HIGHLIGHT, HOVERED, edgeWeight = HOVERED_EDGES),
    Mark(HIGHLIGHT, if (whole) WHOLE_AND_HOVERED else PICKED_AND_HOVERED, edgeWeight = PICKED_EDGES),
)

/**
 * What the pointer reaches: [ofBody] for what holds for a whole body, null where its faces are asked one by one, as
 * [ofFace] answers.
 */
internal class PicksReach(val ofBody: (String) -> Boolean?, val ofFace: (FaceKey) -> Boolean) : (FaceKey) -> Boolean {
    override fun invoke(face: FaceKey): Boolean = ofBody(face.body) ?: ofFace(face)

    companion object {
        /** What reaches whole bodies, as [reached] says of each. */
        fun ofBodies(reached: (String) -> Boolean) = PicksReach(reached) { reached(it.body) }

        /** Every face. */
        val ALL = ofBodies { true }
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

/** Whether [this], in order, holds any id from [first] to [last]: the first not below [first] found by halving. */
private fun IntArray.anyIn(first: Int, last: Int): Boolean {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (this[middle] < first) low = middle + 1 else high = middle
    }
    return low < size && this[low] <= last
}

/** Whether [this], in order, holds [id]: halved till found, no number boxed. */
private fun IntArray.holds(id: Int): Boolean {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        when {
            this[middle] < id -> low = middle + 1
            this[middle] > id -> high = middle - 1
            else -> return true
        }
    }
    return false
}
