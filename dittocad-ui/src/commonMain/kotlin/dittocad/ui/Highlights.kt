package dittocad.ui

import androidx.compose.material3.ColorScheme
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.viewport.Apart
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.MarkLayer
import dittocad.viewport.MarkRuns
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.Weak
import dittocad.viewport.anewSince

/** The faces marked over their shading: those picked, those pointed at, and those failures name. */
internal class Highlights(val picked: List<FaceKey>, val pointed: List<FaceKey>, val failed: Set<FaceName>, val whole: Boolean)

/**
 * The marks over each face id: the faces out of [reach] while an element is edited in place in the faded layer, a
 * little darkened and seen through as one sheet, the faces a failure names in the error colour, the picked faces in
 * [HIGHLIGHT], those pointed at more lightly, every other face unmarked; the faces of a body [seeThrough] says is, a tool volume, painted see-through; and the last good
 * result drawn beside a failure faded and see-through. The marks of the bodies drawn after the scene's own are those
 * [kept] made last while those bodies are the same and each is marked as it was then, none of its faces lit.
 */
internal fun marksOf(
    scene: Scene,
    highlights: Highlights,
    reach: PicksReach,
    colors: ColorScheme,
    seeThrough: (String) -> Boolean,
    kept: MarksKept? = null,
): List<Mark?> {
    val marking = Marking(scene, highlights, colors, reach, seeThrough)
    val after = scene.after
    val ownFaces = scene.found.faceCount
    val lastId = scene.faceCount
    if (kept == null) return RunMarks.Making(lastId + 1).also { marking.mark(it, scene.bodies, 0, 0) }.made()
    if (scene.afterDrawn.isEmpty()) return kept.ownMarksOf(scene.found, marking)
    val own = kept.ownMarksOf(scene.found, marking)
    // The faces of the bodies the scene does not draw ([Scene.aside]) marked with the rest after its own, passed by.
    val aside = scene.asideFaces
    val marks = kept.afterMarksOf(after, ownFaces, aside, marking)
    return Followed(own, marks, aside)
}

/**
 * The marks of the bodies drawn after a scene's own, as last made: made again only where those bodies are others, or one
 * of them is marked otherwise. Each step of one part's edit marked every other part's faces anew (558 parts, 2026-11-24).
 */
internal class MarksKept {
    private var bodies: SceneBodies? = null
    private var made: RunMarks? = null
    private var key: List<Any?>? = null
    private var answers: List<Any?>? = null

    var afterChecked = 0L
        private set

    // How each body was marked whole, by its place: see-through, of the last good result, and reached or not.
    private var ways = ByteArray(0)

    /** How many times the marks of the bodies after a scene's own were made: work, counted and never timed. */
    var madeAgain = 0
        private set

    // The marks of the bodies a scene's own are laid over ([SceneBodies.layers]), none of their faces lit, as last made.
    private var ownBase: Weak<SceneBodies>? = null
    private var ownKey: List<Any?>? = null
    private var ownMade: RunMarks? = null

    /** How many of the scenes' own bodies were marked: work, counted and never timed. */
    var ownMarked = 0L
        private set

    /**
     * The marks of [own]'s faces, a scene's own, by their ids: those of the bodies found before an edit made once for
     * all its steps while they are marked alike, and over them those of the bodies the step drew anew and of the few with
     * a face lit. Where how they are marked cannot be known the same, each is marked.
     */
    fun ownMarksOf(own: SceneBodies, marking: Marking): MarkList {
        val key = marking.ownKey
        if (key == null) {
            ownMarked += own.bodies.size
            return RunMarks.Making(own.faceCount + 1).also { marking.mark(it, own.bodies, 0, 0) }.made()
        }
        val layers = own.layers
        val base = ownMade?.takeIf { ownBase?.get() === layers.base && ownKey == key } ?: run {
            ownMarked += layers.base.bodies.size
            val making = RunMarks.Making(layers.base.faceCount + 1)
            marking.unlit().mark(making, layers.base.bodies, 0, 0)
            ownBase = Weak(layers.base)
            ownKey = key
            making.made().also { ownMade = it }
        }
        val places = (marking.litPlaces(own) + (0 until layers.comeAt.size).map { layers.comeAt[it] }).sorted()
        if (places.isEmpty()) return base
        ownMarked += places.size
        val over = RunMarks.Making(own.faceCount + 1)
        for (place in places) marking.mark(over, listOf(own.bodies[place]), own.firstAt(place), 0)
        return LaidMarks(
            own.faceCount + 1,
            base,
            over.made(),
            IntArray(places.size) { own.firstAt(places[it]) + 1 },
            IntArray(places.size) { own.firstAt(places[it]) + own.bodies[places[it]].mesh.faces.size },
        )
    }

    /** How many of the bodies after a scene's own were marked for a lit face: work, counted and never timed. */
    var afterLitMarked = 0L
        private set

    /**
     * The marks of [after]'s faces, by their place among its faces, drawn after a scene's own [ownFaces] faces, with
     * [aside] not drawn: the unlit marks kept once, and only the bodies with a face lit overlaid on top.
     */
    fun afterMarksOf(after: SceneBodies, ownFaces: Int, aside: IntRange, marking: Marking): MarkList {
        val base = marksOf(after, ownFaces, marking.unlit())
        val places = marking.afterLitPlaces(after, ownFaces, aside)
        if (places.isEmpty()) return base
        afterLitMarked += places.size
        val asideCount = if (aside.isEmpty()) 0 else aside.last - aside.first + 1
        val over = RunMarks.Making(after.faceCount)
        for (place in places) {
            val firstAfter = after.firstAt(place)
            val firstSceneId = ownFaces + 1 + firstAfter - if (asideCount > 0 && firstAfter > aside.last) asideCount else 0
            marking.mark(over, listOf(after.bodies[place]), firstSceneId - 1, firstAfter - firstSceneId)
        }
        return LaidMarks(
            after.faceCount,
            base,
            over.made(),
            IntArray(places.size) { after.firstAt(places[it]) },
            IntArray(places.size) { after.firstAt(places[it]) + after.bodies[places[it]].mesh.faces.size - 1 },
        )
    }

    /** The marks of [after]'s faces, by their place among its faces, drawn after a scene's own [ownFaces] faces. */
    fun marksOf(after: SceneBodies, ownFaces: Int, marking: Marking): RunMarks {
        val key = marking.key
        val last = made
        if (last != null && key == this.key && unchanged(bodies, after, marking)) {
            bodies = after
            return last
        }
        madeAgain++
        answers = marking.ownKey
        ways = if (answers == null) ByteArray(after.bodies.size) { marking.wayOf(after.bodies[it].id) } else ByteArray(0)
        afterChecked += after.bodies.size
        this.key = key
        bodies = after
        val making = RunMarks.Making(after.faceCount)
        marking.mark(making, after.bodies, ownFaces, -ownFaces - 1)
        return making.made().also { made = it }
    }

    private fun unchanged(before: SceneBodies?, after: SceneBodies, marking: Marking): Boolean = when {
        before == null || answers != marking.ownKey -> false
        answers == null -> before === after && after.bodies.indices.all { at ->
            afterChecked++
            ways[at] == marking.wayOf(after.bodies[at].id)
        }
        else -> before === after || after.anewSince(before)?.all {
            afterChecked++
            marking.independentOfFaces(it.id)
        } == true
    }
}

/**
 * [own]'s marks, then [kept]'s but those of the faces [aside], read through: the background's and the scene's own faces'
 * first.
 */
private class Followed(private val own: MarkList, private val kept: MarkList, private val aside: IntRange) :
    AbstractList<Mark?>(),
    MarkRuns {
    private val after: List<Mark?> = if (aside.isEmpty()) kept else Apart(kept, aside.first, aside.last - aside.first + 1)

    override val size: Int get() = own.size + after.size

    override fun get(index: Int): Mark? = if (index < own.size) own[index] else after[index - own.size]

    override fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean = when {
        other === this -> true
        other !is Followed || other.own.size != own.size -> false
        last < own.size -> own.markedAs(other.own, first, last)
        first >= own.size -> other.aside == aside && afterMarkedAs(other.kept, first - own.size, last - own.size)
        else -> false
    }

    // Whether the faces of places [first] to [last] after the scene's own are marked as [other] marks them: the same
    // marks kept, or the same runs of them, the faces [aside] passed by.
    private fun afterMarkedAs(other: MarkList, first: Int, last: Int): Boolean {
        if (other === kept) return true
        if (aside.isEmpty() || last < aside.first) return kept.markedAs(other, first, last)
        if (first < aside.first) return false
        val count = aside.last - aside.first + 1
        return kept.markedAs(other, first + count, last + count)
    }
}

/** Marks by face id that say of a run of them that they are as another's. */
internal interface MarkList :
    List<Mark?>,
    MarkRuns

/**
 * [base]'s marks, but those of the faces of ids [firsts] to [lasts], a run for each body marked apart from it, which are
 * [over]'s: read through, never copied.
 */
private class LaidMarks(
    override val size: Int,
    private val base: RunMarks,
    private val over: RunMarks,
    private val firsts: IntArray,
    private val lasts: IntArray,
) : AbstractList<Mark?>(),
    MarkList {
    override fun get(index: Int): Mark? = runsOf(index, index)?.get(index)

    // What marks ids [first] to [last], where one of the two marks them all; null where neither does.
    private fun runsOf(first: Int, last: Int): RunMarks? {
        var low = 0
        var high = firsts.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (lasts[middle] < first) low = middle + 1 else high = middle
        }
        return when {
            low == firsts.size || last < firsts[low] -> base
            first >= firsts[low] && last <= lasts[low] -> over
            else -> null
        }
    }

    override fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean {
        if (other === this) return true
        val mine = runsOf(first, last) ?: return false
        val theirs = if (other is LaidMarks) other.runsOf(first, last) else other
        return theirs != null && mine.markedAs(theirs, first, last)
    }
}

/** How a face of [scene] is marked over its shading, as [highlights] light it, in [colors]. */
internal class Marking(
    private val scene: Scene,
    private val highlights: Highlights,
    private val colors: ColorScheme,
    private val reach: PicksReach,
    private val seeThrough: (String) -> Boolean,
) {
    private val faded = Mark(colors.background.toRgb(), DARKENED, layer = MarkLayer.FADED)
    private val failure = Mark(colors.error.toRgb(), FAILED)
    private val gone = Mark(colors.background.toRgb(), GONE, opacity = LAST_GOOD)
    private val lit = litMarks(highlights.whole)
    private val clear = Mark(colors.primary.toRgb(), 0.0)

    /** What marks a face neither lit nor failing in [highlights]: the faces a failure names, and the colours. */
    val key: List<Any?> = listOf(highlights.failed, faded, failure, gone, clear)

    /**
     * What marks a face of the scene's own bodies that is not lit: [key], what is reached and what is seen through; null
     * where either is not known by what it answers from.
     */
    val ownKey: List<Any?>? = (seeThrough as? SeenThrough)?.let { through -> reach.answers?.let { listOf(key, it, through.ids) } }

    fun independentOfFaces(body: String): Boolean = when (reach.ofBody(body)) {
        false -> true
        true -> highlights.failed.isEmpty()
        null -> false
    }

    /** This with nothing lit. */
    fun unlit() = if (highlights.picked.isEmpty() && highlights.pointed.isEmpty()) {
        this
    } else {
        Marking(scene, Highlights(emptyList(), emptyList(), highlights.failed, highlights.whole), colors, reach, seeThrough)
    }

    /** The places among [own], the scene's own bodies, of those with a face picked or pointed at. */
    fun litPlaces(own: SceneBodies): Set<Int> =
        (picked.asSequence() + pointed.asSequence()).filter { it in 1..own.faceCount }.mapTo(HashSet()) { own.holding(it - 1) }

    /** The places among [after], the bodies after a scene's own, of those with a face picked or pointed at. */
    fun afterLitPlaces(after: SceneBodies, ownFaces: Int, asideFaces: IntRange): List<Int> {
        val asideCount = if (asideFaces.isEmpty()) 0 else asideFaces.last - asideFaces.first + 1
        return (picked.asSequence() + pointed.asSequence())
            .filter { it > ownFaces }
            .map { id ->
                val drawn = id - ownFaces - 1
                if (asideCount == 0 || drawn < asideFaces.first) drawn else drawn + asideCount
            }
            .filter { it in 0 until after.faceCount }
            .mapTo(HashSet()) { after.holding(it) }
            .sorted()
    }

    // Each mark made see-through once, not once a face.
    private val seen = HashMap<Mark?, Mark>()

    // Which faces are picked and pointed at, by id, in order: few, whatever the faces drawn, and asked of every face
    // without boxing its id, as a set of them did (the RC buggy's every face, a chamfer picked, 2026-11-19).
    private val picked = highlights.picked.map { scene.idOf(it) }.toIntArray().apply { sort() }
    private val pointed = highlights.pointed.map { scene.idOf(it) }.toIntArray().apply { sort() }

    /** How body [body] is marked whole: whether it is reached, or its faces asked one by one, seen through, or of the last good result. */
    fun wayOf(body: String): Byte {
        val reached = when (reach.ofBody(body)) {
            null -> FACE_BY_FACE
            true -> REACHED
            false -> 0
        }
        return (reached or (if (seeThrough(body)) SEEN_THROUGH else 0) or (if (lastGood(body)) LAST_GOOD_BODY else 0)).toByte()
    }

    /**
     * Marks [bodies]' faces into [marks], the first of them of id [before] + 1, each made at its id moved by [shift]:
     * body by body, its faces' ids in a run. What holds for a whole body is asked once, a face named only where its reach
     * is asked of it alone, and a body all of whose faces are marked alike held as one run, not a mark a face (every face
     * of a large file's 642 parts named and marked one by one as each new result was drawn, 2026-11-19).
     */
    fun mark(marks: RunMarks.Making, bodies: List<SceneBody>, before: Int, shift: Int) {
        var id = before
        for (body in bodies) {
            val clear = seeThrough(body.id)
            val reached = reach.ofBody(body.id)
            val old = lastGood(body.id)
            val faces = body.mesh.faces.size
            marks.body(id + 1 + shift, faces)
            // A body none of whose faces is lit or named by a failure, its reach the same for all of them, is marked
            // whole without a look at each face: a frame asks this of every body, and few have any face lit.
            val whole = reached?.let { ofWhole(id + 1, id + faces, old, it) }
            if (whole != null) {
                marks.alike(if (clear) seenThrough(whole.mark) else whole.mark)
                id += faces
                continue
            }
            for (face in body.mesh.faces) {
                id++
                val mark = of(id, old, face.face, reached ?: reach.ofFace(FaceKey(body.id, face.face)))
                marks.face(if (clear) seenThrough(mark) else mark)
            }
        }
    }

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
) : AbstractList<Mark?>(),
    MarkList {
    override fun get(index: Int): Mark? {
        if (index !in 0 until size) throw IndexOutOfBoundsException("$index of $size")
        val run = runAt(index)
        if (run < 0) return null
        val faces = apart[run]
        return if (faces != null) faces[index - starts[run]] else alike[run]
    }

    // The last run starting at or before [index]; -1 where none does.
    private fun runAt(index: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (starts[middle] <= index) low = middle else high = middle - 1
        }
        return if (starts.isEmpty() || starts[low] > index) -1 else low
    }

    // Where run [run] ends: the id past its last face.
    private fun endOf(run: Int): Int = if (run + 1 < starts.size) starts[run + 1] else size

    /**
     * True where ids [first] to [last] lie within one run here and one in [other], marked alike with one mark in both,
     * or with the very same marks face by face: a body none of whose faces is lit asked once, never a face of it.
     */
    override fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean = when {
        other === this -> true
        other is LaidMarks -> other.markedAs(this, first, last)
        other !is RunMarks || last >= size || last >= other.size -> false
        else -> markedAsRuns(other, first, last)
    }

    private fun markedAsRuns(other: RunMarks, first: Int, last: Int): Boolean {
        val run = runAt(first)
        val theirs = other.runAt(first)
        if (run < 0 || theirs < 0) return false
        if (last >= endOf(run) || last >= other.endOf(theirs)) return false
        val faces = apart[run]
        val their = other.apart[theirs]
        return when (faces) {
            null -> their == null && alike[run] === other.alike[theirs]
            else -> faces === their && starts[run] == other.starts[theirs]
        }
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

// How a body is marked whole, a bit each.
private const val REACHED = 1
private const val FACE_BY_FACE = 2
private const val SEEN_THROUGH = 4
private const val LAST_GOOD_BODY = 8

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
 * [ofFace] answers. While [answers], what they answer from, are equal, two answer alike; null where that is not known.
 */
internal class PicksReach(val ofBody: (String) -> Boolean?, val answers: List<Any?>? = null, val ofFace: (FaceKey) -> Boolean) :
    (FaceKey) -> Boolean {
    override fun invoke(face: FaceKey): Boolean = ofBody(face.body) ?: ofFace(face)

    companion object {
        /** What reaches whole bodies, as [reached] says of each. */
        fun ofBodies(answers: List<Any?>? = null, reached: (String) -> Boolean) = PicksReach(reached, answers) { reached(it.body) }

        /** Nothing. */
        val NONE = ofBodies(listOf(false)) { false }

        /** Every face. */
        val ALL = ofBodies(listOf(true)) { true }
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

// How far the faded layer's faces are darkened towards the background, besides being seen through as one.
private const val DARKENED = 0.2

// How far the last good result drawn beside a failure is faded towards the background.
private const val GONE = 0.68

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
