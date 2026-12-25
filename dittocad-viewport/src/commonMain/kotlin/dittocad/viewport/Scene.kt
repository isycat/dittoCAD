package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.concurrent.Volatile

/** A colour as 8-bit red, green and blue. */
data class Rgb(val red: Int, val green: Int, val blue: Int) {
    fun argb(shade: Double = 1.0): Int {
        fun channel(value: Int) = (value * shade).toInt().coerceIn(0, MAX_CHANNEL)
        return (OPAQUE shl ALPHA_SHIFT) or (channel(red) shl RED_SHIFT) or (channel(green) shl GREEN_SHIFT) or
            channel(blue)
    }

    private companion object {
        const val MAX_CHANNEL = 255
        const val OPAQUE = 0xFF
        const val ALPHA_SHIFT = 24
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
    }
}

/**
 * How a surface answers light besides its colour, each from 0 to 1: how [metallic] it is, a metal mirroring what is
 * round it in its own colour; its [roughness], from polished to matt; the colour it glows in whatever the light
 * ([emissive], black for none) and how strongly, [glowIntensity] times that colour, up to [MOST_GLOW]; and its
 * [opacity], how much of what is behind it it hides. [PLAIN] is a colour's alone.
 */
data class Finish(
    val metallic: Double = 0.0,
    val roughness: Double = ROUGHNESS,
    val emissive: Rgb = NO_GLOW,
    val opacity: Double = 1.0,
    val glowIntensity: Double = 1.0,
) {
    companion object {
        /** The most a glow's intensity goes to: ten times its colour, past which it is white whatever the colour. */
        const val MOST_GLOW = 10.0

        /** How rough a surface is where nothing says: as the view has always lit volumes. */
        const val ROUGHNESS = 0.5
        val NO_GLOW = Rgb(0, 0, 0)
        val PLAIN = Finish()
    }
}

/**
 * A body as the viewport shows it: its exact geometry for picking and measuring, and its display mesh, in its [color]
 * and [finish], its faces named in [faceColors] in theirs and those named in [faceFinishes] finished as they say, each
 * of its mesh's faces as much shown as [shown] says.
 */
class SceneBody(
    val id: String,
    @property:InPart
    val body: Body,
    val mesh: BodyMesh,
    val color: Rgb,
    val faceColors: Map<FaceName, Rgb> = emptyMap(),
    val finish: Finish = Finish.PLAIN,
    val faceFinishes: Map<FaceName, Finish> = emptyMap(),
    /**
     * How much of each of [mesh]'s faces shows, by its place there, as a volume without end fades out past where it acts
     * ([faded]); all of each where empty.
     */
    val shown: List<Double> = emptyList(),
    /**
     * Where it is drawn from where its [body] and [mesh] stand: a rigid motion, or one in a mirror, that a placed part's
     * solid is read through, never copied for the place ([placed]); null where they stand where it is drawn. Its faces,
     * edges and vertices, as picked and selected, are its body's own, where the body stands.
     */
    @property:MeshPlacing
    val placement: Transform? = null,
    /**
     * How its [body]'s points are carried into the frame of the part it is a volume of, where values written into the
     * part's features stand: a file's solid placed in its part stands apart from the part's frame. Null where the body
     * stands in the part's frame. Its keys carry it ([FaceKey.own]).
     */
    val own: Transform? = null,
    /**
     * Whether, seen through, it gives way to what else is drawn where it stands: a trace of how the model stood, on much
     * the same surfaces as the model itself, whose faces would flicker through each other.
     */
    val givesWay: Boolean = false,
) {
    /** [point], of its body or mesh, where it is drawn. */
    @MeshPlacing
    fun placed(point: Vec3): Vec3 = placement?.point(point) ?: point

    /** [direction], in its body or mesh, as it is drawn. */
    @MeshPlacing
    fun placedAlong(direction: Vec3): Vec3 = placement?.direction(direction) ?: direction

    /** [box], about some of its body or mesh, about where that is drawn. */
    @MeshPlacing
    fun placed(box: Aabb): Aabb = placement?.let(box::movedBy) ?: box

    // Its mesh's box where it is drawn, found the first time asked.
    @Volatile
    private var boxFound: Aabb? = null

    /** A box round its volume where it is drawn: its solid's exact box where it stands, carried there. */
    @OptIn(InPart::class, MeshPlacing::class)
    val bounds: Aabb get() = placed(body.bounds)

    /** The box of its mesh where it is drawn; null where the mesh has no point. */
    val box: Aabb?
        get() = if (placement == null) mesh.box else boxFound ?: mesh.box?.let(::placed)?.also { boxFound = it }

    /**
     * The motion the mesh its own is a rigid move of ([BodyMesh.motion]) is drawn under: that move, then its
     * [placement]; null where it is drawn as it is.
     */
    @MeshPlacing
    val meshMotion: Transform?
        get() {
            val own = mesh.motion?.transform
            val placed = placement ?: return own
            return own?.let(placed::after) ?: placed
        }

    /** How much of the face at [index] in [mesh] shows, besides its finish: all of it but where it fades. */
    fun shownAt(index: Int): Double = shown.getOrNull(index) ?: 1.0

    /** The colour [face] is drawn in. */
    fun colorOf(face: Face): Rgb = faceColors[face.name] ?: color

    /** How [face] answers light. */
    fun finishOf(face: Face): Finish = faceFinishes[face.name] ?: finish

    /** Whether any of it is seen through by its own finish, whatever marks it. */
    val seenThrough: Boolean = finish.opacity < 1.0 || faceFinishes.values.any { it.opacity < 1.0 } || shown.any { it < 1.0 }

    /** Whether it draws as [other] does: the same id, body and mesh, in the same colours and finishes, as much shown. */
    fun looksAs(other: SceneBody): Boolean = id == other.id && body === other.body && mesh === other.mesh && color == other.color &&
        faceColors == other.faceColors && finish == other.finish && faceFinishes == other.faceFinishes && shown == other.shown &&
        placement == other.placement && own == other.own && givesWay == other.givesWay

    // Its faces as keys drawn where a scene draws it, named the first time a scene asks: once a body for each way it is
    // seen, however many scenes draw it so.
    @Volatile
    private var keys: Pair<Transform?, List<FaceKey>>? = null

    /**
     * Its faces as keys, in its mesh's order, drawn by its [placement] and then by [seen], how the scene carries it on
     * from there; [work] counts each face named.
     */
    internal fun keys(work: Work, seen: Transform?): List<FaceKey> {
        val drawn = seen?.let { carried -> placement?.let(carried::after) ?: carried } ?: placement
        keys?.let { (by, kept) -> if (by == drawn) return kept }
        return keysNamed(id, mesh, drawn, own, work).also { keys = drawn to it }
    }
}

/**
 * The names of the few faces an edge bounds or a vertex meets, in one array, in the order of the set they are [held]
 * from: equal to any set of the same names. A hash set for each of a large file's edges and vertices took several times
 * the room of the names it held.
 */
class FaceNames private constructor(private val names: Array<FaceName>) : AbstractSet<FaceName>() {
    override val size: Int get() = names.size

    override fun iterator(): Iterator<FaceName> = names.iterator()

    override fun contains(element: FaceName): Boolean = names.any { it == element }

    companion object {
        /** The names of [set], in its order. */
        fun held(set: Set<FaceName>): Set<FaceName> = set as? FaceNames ?: FaceNames(set.toTypedArray())
    }
}

/**
 * Bodies drawn in order, with where each one's faces start among theirs, how many faces they have, and where each id
 * stands among them: found once, however many scenes draw them after their own ([Scene]). The volumes of every part but
 * the one being edited, drawn alike at each step of its edit.
 */
class SceneBodies private constructor(
    // Bodies drawn first, as found before: those an edit left as they were, found once however many edits come after.
    private val lead: SceneBodies?,
    // The bodies drawn after [lead], found here.
    private val own: List<SceneBody>,
    // Bodies drawn in place of [lead]'s, by their places, each with the id and as many faces as the one it stands in
    // for: so where everything stands is as [lead] found it ([patched]). None where [own] are drawn after the lead.
    private val patches: Map<Int, SceneBody> = emptyMap(),
) {
    constructor(bodies: List<SceneBody>) : this(null, bodies)

    /** The bodies, in order. */
    val bodies: List<SceneBody> = when {
        patches.isNotEmpty() -> Patched(checkNotNull(lead).bodies, patches)
        lead == null || lead.bodies.isEmpty() -> own
        else -> Joined(lead.bodies, own)
    }

    private val leadCount = lead?.bodies?.size ?: 0

    private val leadFaces = lead?.faceCount ?: 0

    // Where each of its own bodies' faces start among theirs, after the lead's.
    private val firsts = IntArray(own.size).also { firsts ->
        own.indices.fold(0) { first, at -> first.also { firsts[at] = it } + own[at].mesh.faces.size }
    }

    /** How many faces they have. */
    val faceCount: Int = leadFaces + own.sumOf { it.mesh.faces.size }

    /**
     * A box round the bodies as drawn, from their meshes' boxes, never their volumes' exact bounds: found once for these
     * bodies, however many scenes draw them; null where none has a point.
     */
    val box: Aabb? by lazy { bodies.mapNotNull { it.box }.reduceOrNull(Aabb::union) }

    // Each of its own bodies' ids' first place among [bodies], and the places of the few ids drawn more than once: one
    // map entry a body, no list for each.
    private val index: Pair<Map<String, Int>, Map<String, List<Int>>> by lazy {
        val first = HashMap<String, Int>(own.size * 2)
        val repeated = HashMap<String, MutableList<Int>>()
        own.forEachIndexed { index, body ->
            val at = leadCount + index
            val was = lead?.firstPlaceOf(body.id) ?: first[body.id]
            if (was == null) {
                first[body.id] = at
            } else {
                repeated.getOrPut(body.id) { lead?.placesOf(body.id).orEmpty().toMutableList().ifEmpty { mutableListOf(was) } } += at
            }
        }
        first to repeated
    }

    /** These bodies, then [after], [lead]'s found once, however many come after them. */
    fun then(after: List<SceneBody>): SceneBodies =
        if (lead == null || patches.isNotEmpty()) SceneBodies(this, after) else SceneBodies(lead, own + after)

    /**
     * How many of the first of these bodies [other] draws first as well, as found once for both: those of the lead
     * both were found after ([then]), or 0 where they were not.
     */
    fun leadSharedWith(other: SceneBodies): Int = if (lead != null && (other === lead || other.lead === lead)) leadCount else 0

    /**
     * What of the bodies these were found after ([then]) [other] draws first as well, as found once for both: those of
     * the lead both were found after, but at the places one of them draws a body in place of the lead's ([patched]).
     * Null where they share none so.
     */
    fun sharedWith(other: SceneBodies): Shared? {
        val mine = lead ?: return null
        val (root, ownPatches) = mine.rooted()
        val theirs = listOfNotNull(other, other.lead).firstOrNull { it.rooted().first === root } ?: return null
        val differing = theirs.rooted().second.keys.let { if (it.isEmpty()) ownPatches.keys else ownPatches.keys + it }
        return Shared(mine.bodies.size, differing)
    }

    // The bodies these draw in place of others' as found, and those others: those of the lead where none come after it,
    // themselves where they draw none in place.
    private fun rooted(): Pair<SceneBodies, Map<Int, SceneBody>> = when {
        patches.isNotEmpty() -> checkNotNull(lead) to patches
        lead != null && own.isEmpty() -> lead.rooted()
        else -> this to emptyMap()
    }

    /**
     * These bodies over those they were found after ([then], [patched]): all found once, where they were found whole or a
     * body drawn after the lead has an id of the lead's.
     */
    val layers: SceneLayers by lazy {
        val (root, before) = lead?.rooted() ?: (this to patches)
        val drawnBy = if (patches.isNotEmpty()) patches else before
        if (root === this || own.any { it.id in root }) return@lazy SceneLayers.whole(this)
        val at = drawnBy.keys.sorted()
        SceneLayers(
            root,
            Places(at.toIntArray()),
            at.map(drawnBy::getValue) + own,
            Places(IntArray(at.size + own.size) { if (it < at.size) at[it] else leadCount + it - at.size }),
        )
    }

    /**
     * These bodies with each of [drawn] in place of the one of its id, all else as found here, never found again:
     * an edit that made a few volumes anew where they stood. Null where one of them stands in for none, or for more than
     * one, or has another number of faces than the one it stands in for.
     */
    fun patched(drawn: List<SceneBody>): SceneBodies? {
        if (drawn.isEmpty()) return this
        val (root, before) = rooted()
        val into = HashMap(before)
        for (body in drawn) {
            val at = root.firstPlaceOf(body.id)?.takeIf {
                !root.repeats(body.id) && root.bodies[it].mesh.faces.size == body.mesh.faces.size
            }
            into[at ?: return null] = body
        }
        return SceneBodies(root, emptyList(), into)
    }

    /**
     * What one [SceneBodies] shares with another ([sharedWith]): their first [count] bodies, the same but at the places
     * [differing].
     */
    class Shared(val count: Int, val differing: Set<Int>)

    // Boxes round the first bodies and round the last, found once for these bodies ([boxApart]).
    internal val boxRuns: BoxRuns by lazy { BoxRuns(bodies) }

    /** Where the faces of the body at [at] start among theirs. */
    fun firstAt(at: Int): Int = if (at < leadCount) checkNotNull(lead).firstAt(at) else leadFaces + firsts[at - leadCount]

    /** The first place of a body of id [id] among them; null where none is. */
    internal fun firstPlaceOf(id: String): Int? = lead?.firstPlaceOf(id) ?: index.first[id]

    /** Whether a body of id [id] is among them. */
    operator fun contains(id: String): Boolean = firstPlaceOf(id) != null

    /** Whether more than one body of id [id] is among them. */
    internal fun repeats(id: String): Boolean = id in index.second || lead?.repeats(id) == true

    /** The places of the bodies of id [id] among them, in order. */
    internal fun placesOf(id: String): List<Int> =
        index.second[id] ?: lead?.placesOf(id)?.takeIf { it.isNotEmpty() } ?: firstPlaceOf(id)?.let(::listOf).orEmpty()

    /** The place of the body that holds the face at [face] among theirs. */
    // The last body whose faces start at or before [face] holds it: every body after that one starts past it.
    fun holding(face: Int): Int {
        if (face < leadFaces && lead != null) return lead.holding(face)
        var low = 0
        var high = firsts.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (leadFaces + firsts[middle] <= face) low = middle else high = middle - 1
        }
        return leadCount + low
    }

    companion object {
        /** No bodies. */
        val NONE = SceneBodies(emptyList())
    }
}

/**
 * Each place these bodies draw another volume than [earlier] drew there: [changed] is told the volume [earlier] drew
 * and the one these draw, either null where none is. Where both were found after one lead ([sharedWith]), only the
 * places either draws in place of the lead's and those after it are gone through; otherwise every place is, as when
 * these were found whole.
 */
fun SceneBodies.eachChangedSince(earlier: SceneBodies, changed: (was: Body?, now: Body?) -> Unit) {
    if (this === earlier) return
    val now = bodies
    val was = earlier.bodies
    val at = { place: Int ->
        val before = if (place < was.size) was[place].body else null
        val after = if (place < now.size) now[place].body else null
        if (before !== after) changed(before, after)
    }
    val shared = sharedWith(earlier)
    if (shared == null) {
        for (place in 0 until maxOf(was.size, now.size)) at(place)
        return
    }
    for (place in shared.differing) at(place)
    for (place in shared.count until maxOf(was.size, now.size)) at(place)
}

/** [base]'s items, but at the places [patches] names, read through, never copied. */
private class Patched<T>(private val base: List<T>, patches: Map<Int, T>) : AbstractList<T>() {
    // The few places patched, looked through in order: no place boxed to be looked up, each item read.
    private val places = patches.keys.toIntArray()
    private val items = places.map { patches.getValue(it) }

    override val size: Int get() = base.size

    override fun get(index: Int): T {
        for (at in places.indices) if (places[at] == index) return items[at]
        return base[index]
    }
}

/** A box round the bodies as drawn but those at the places [apart], as [SceneBodies.box]; null where none of them has a point. */
fun SceneBodies.boxApart(apart: IntRange): Aabb? = if (apart.isEmpty()) box else boxRuns.apart(apart)

/** Boxes round the first of [bodies] and round the last, by how many: a box round all but a run of them from two. */
internal class BoxRuns(bodies: List<SceneBody>) {
    private val before = bodies.runningFold(null as Aabb?) { box, body -> listOfNotNull(box, body.box).reduceOrNull(Aabb::union) }
    private val after = bodies.asReversed().runningFold(null as Aabb?) { box, body ->
        listOfNotNull(box, body.box).reduceOrNull(Aabb::union)
    }

    /** A box round the bodies but those at the places [apart]. */
    fun apart(apart: IntRange): Aabb? = listOfNotNull(before[apart.first], after[before.size - 2 - apart.last]).reduceOrNull(Aabb::union)
}

/** How many faces the bodies before the one at [at] have: all of theirs where [at] is past the last. */
internal fun SceneBodies.facesBefore(at: Int): Int = if (at >= bodies.size) faceCount else firstAt(at)

/** [base]'s items but the [count] from [first], read through, never copied. */
class Apart<T>(private val base: List<T>, private val first: Int, private val count: Int) : AbstractList<T>() {
    override val size: Int get() = base.size - count

    override fun get(index: Int): T = base[if (index < first) index else index + count]
}

/** [head]'s items, then [tail]'s, read through, never copied. */
private class Joined<T>(private val head: List<T>, private val tail: List<T>) : AbstractList<T>() {
    override val size: Int get() = head.size + tail.size

    override fun get(index: Int): T = if (index < head.size) head[index] else tail[index - head.size]
}

/**
 * Everything the viewport draws, with every face numbered for the identity buffer (0 is the background): its [own]
 * bodies, then those drawn [after] them. What is found of [after], where its faces start and where its ids stand, is
 * found once however many scenes draw it, so a scene made each step of an edit of one part finds only its own bodies'.
 */
class Scene(
    /** Its own bodies, as found: drawn first. */
    private val ownIndex: SceneBodies,
    /** The bodies drawn after its own, as found once however many scenes draw them. */
    val after: SceneBodies,
    /**
     * How the bodies [after] its own are carried from where they stand to where its own are drawn: the view's frame,
     * undone, as a part is edited in its own frame among the others standing where the assembly places them. Null where
     * they stand where its own are drawn. Their volumes and meshes stay where they stand, so a part opened or left places
     * none of the others again ([seenAfter] reads a point of theirs where it is drawn).
     */
    @property:MeshPlacing
    val afterSeen: Transform? = null,
    /**
     * The places among [after]'s bodies of those it does not draw: the part it draws as its own, which [after] holds too
     * where the assembly places it, so the bodies after its own are the same whichever part is opened, and a part opened
     * or left finds none of the others again (PERF-67). Empty where it draws them all.
     */
    val aside: IntRange = IntRange.EMPTY,
) {
    constructor(own: List<SceneBody>, after: SceneBodies, afterSeen: Transform? = null, aside: IntRange = IntRange.EMPTY) :
        this(SceneBodies(own), after, afterSeen, aside)

    constructor(bodies: List<SceneBody>) : this(bodies, SceneBodies.NONE)

    /** Its own bodies, drawn first. */
    val own: List<SceneBody> get() = ownIndex.bodies

    /** Its own bodies as found, for a scene that draws them as this one does to find them no more. */
    val found: SceneBodies get() = ownIndex

    // How many of [after]'s bodies it does not draw ([aside]), and where their faces start and how many they have among
    // [after]'s faces.
    private val asideCount = if (aside.isEmpty()) 0 else aside.last - aside.first + 1
    private val asideFirstFace = if (asideCount == 0) 0 else after.firstAt(aside.first)
    private val asideFaceCount = if (asideCount == 0) 0 else after.facesBefore(aside.last + 1) - asideFirstFace

    /** The places among [after]'s faces of those of the bodies it does not draw ([aside]). */
    val asideFaces: IntRange = if (asideCount == 0) IntRange.EMPTY else asideFirstFace until asideFirstFace + asideFaceCount

    /** The bodies drawn after its own: [after]'s, but those [aside]. */
    val afterDrawn: List<SceneBody> = if (asideCount == 0) after.bodies else Apart(after.bodies, aside.first, asideCount)

    /** Every body drawn: its own, then those after them. */
    val bodies: List<SceneBody> = if (afterDrawn.isEmpty()) own else Joined(own, afterDrawn)

    /**
     * A box round every body drawn, from their meshes' boxes ([SceneBodies.box]): the bodies after its own bounded once
     * however many scenes draw them, so a view's centre or its planes' reach asks the meshes nothing again. The exact
     * bounds of every volume, worked out of each face's curves on the window's thread, held the RC buggy half a second
     * at each release of a turn (2026-11-26).
     */
    val box: Aabb? by lazy { listOfNotNull(ownIndex.box, after.boxApart(aside)?.let { seenAfter(it) }).reduceOrNull(Aabb::union) }

    /** The faces, corners and pieces of edges indexed and looked up, and what has been asked of them. */
    val work = Work()

    private val ownCount = own.size

    /** How many faces the scene draws: the highest id a face has. */
    val faceCount: Int = ownIndex.faceCount + after.faceCount - asideFaceCount

    // The place among [after]'s bodies of the body at [at] among [bodies], one drawn after its own.
    private fun afterAt(at: Int): Int = (at - ownCount).let { if (asideCount > 0 && it >= aside.first) it + asideCount else it }

    // The place among [bodies] of the body at [at] among [after]'s; null for one [aside].
    private fun drawnOf(at: Int): Int? = when {
        asideCount == 0 || at < aside.first -> ownCount + at
        at <= aside.last -> null
        else -> ownCount + at - asideCount
    }

    // Where the faces of the body at [at] start among the scene's: a face's id is found from its body and its place in
    // the body's mesh, which the mesh keeps however many scenes draw it.
    private fun firstOf(at: Int): Int = if (at < ownCount) {
        ownIndex.firstAt(at)
    } else {
        afterAt(at).let { ownIndex.faceCount + after.firstAt(it) - if (asideCount > 0 && it > aside.last) asideFaceCount else 0 }
    }

    /**
     * Every face, in id order: each body's keys read through, never copied into one list, so a scene made each step of
     * a drag lists no face of the bodies it draws as they were, however many the model has.
     */
    val faces: List<FaceKey> = object : AbstractList<FaceKey>() {
        override val size: Int get() = faceCount

        override fun get(index: Int): FaceKey {
            if (index !in 0 until faceCount) throw IndexOutOfBoundsException("face $index of $faceCount")
            val at = bodyHolding(index)
            return keyAt(at, index - firstOf(at))
        }

        override fun iterator(): Iterator<FaceKey> = bodies.indices.asSequence().flatMap { keysOf(it) }.iterator()
    }

    /** The key of the face at [face] in the mesh of the body at [body] among [bodies]. */
    fun keyAt(body: Int, face: Int): FaceKey = keysOf(body)[face]

    private fun keysOf(at: Int): List<FaceKey> = bodies[at].keys(work, afterSeen?.takeIf { isAfter(at) })

    private fun bodyHolding(face: Int): Int = if (face < ownIndex.faceCount || afterDrawn.isEmpty()) {
        ownIndex.holding(face)
    } else {
        (face - ownIndex.faceCount).let { if (asideCount > 0 && it >= asideFirstFace) it + asideFaceCount else it }
            .let { checkNotNull(drawnOf(after.holding(it))) }
    }

    // The first place of a body of id [id] among [bodies]; null where none is.
    private fun placeOf(id: String): Int? = ownIndex.firstPlaceOf(id) ?: after.firstPlaceOf(id)?.let { first ->
        drawnOf(first) ?: after.placesOf(id).firstNotNullOfOrNull(::drawnOf)
    }

    fun idOf(key: FaceKey): Int {
        work.add()
        val at = placeOf(key.body) ?: return 0
        val face = bodies[at].mesh.faceIndex[key.face] ?: return 0
        return firstOf(at) + face + 1
    }

    fun keyOf(id: Int): FaceKey? {
        if (id < 1 || id > faceCount) return null
        val at = bodyHolding(id - 1)
        return keyAt(at, id - 1 - firstOf(at))
    }

    /** The faces of the bodies of id [body], in order: looked up, never found by asking every face of the scene. */
    fun facesOf(body: String): List<FaceKey> {
        val (inOwn, inAfter) = ownIndex.firstPlaceOf(body) to after.firstPlaceOf(body)
        val once = !ownIndex.repeats(body) && !after.repeats(body)
        // A body drawn once, as nearly every one is, gives its mesh's keys themselves, never a copy of them.
        if (once && (inOwn == null || inAfter == null)) return (inOwn ?: inAfter?.let(::drawnOf))?.let(::keysOf).orEmpty()
        return (ownIndex.placesOf(body) + after.placesOf(body).mapNotNull(::drawnOf)).flatMap(::keysOf)
    }

    /** The place among [bodies] of the first body of id [id], or null where none is. */
    fun indexOf(id: String): Int? = placeOf(id)

    /** The first body of id [id], or null where none is. */
    fun body(id: String): SceneBody? = placeOf(id)?.let(bodies::get)

    /** The face whose own name is [name] of the first body of id [body], as the scene draws it; null where it draws none. */
    fun keyNamed(body: String, name: FaceName): FaceKey? = body(body)?.let { drawn ->
        drawn.body.faceOfName(name)?.takeIf { it in drawn.mesh.faceIndex }?.let { keyOf(body, it) }
    }

    /** The display mesh of [key], or null where the scene draws no such face. */
    fun meshOf(key: FaceKey): FaceMesh? = body(key.body)?.mesh?.let { mesh -> mesh.faceIndex[key.face]?.let(mesh.faces::get) }

    /** Each body's corners, by the body's id, each place once a body, where drawn: what a pointer snaps to. */
    val corners: List<Pair<String, Vec3>> by lazy {
        bodies.flatMapIndexed { at, body ->
            body.body.vertices.map { it.position }.distinct().map { body.id to drawnAt(at, it) }
        }.also { work.add(it.size) }
    }

    /** The middle of each body's straight edges, by the body's id, each place once a body, where drawn: what a pointer snaps to. */
    val midpoints: List<Pair<String, Vec3>> by lazy {
        bodies.flatMapIndexed { at, body ->
            body.body.edges.filter { it.curve is Line }.map { (it.startVertex.position + it.endVertex.position) / 2.0 }.distinct()
                .map { body.id to drawnAt(at, it) }
        }.also { work.add(it.size) }
    }

    /**
     * The centres of each body's round edges and of its flat faces, by the body's id, each place once a body, where
     * drawn: what a pointer snaps to.
     */
    val centres: List<Pair<String, Vec3>> by lazy {
        bodies.flatMapIndexed { at, body ->
            val round = body.body.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin }
            val flat = body.mesh.faces.filter { it.face.surface is Plane }.mapNotNull { it.centroid }
            (round + flat).distinct().map { body.id to drawnAt(at, it) }
        }.also { work.add(it.size) }
    }

    /** The pieces of each body's edges as they are drawn, by the body's id. */
    val segments: List<Pair<String, Pair<Vec3, Vec3>>> by lazy {
        bodies.flatMapIndexed { at, body ->
            body.mesh.edges.flatMap { it.points.zipWithNext() }.map { (a, b) -> body.id to (drawnAt(at, a) to drawnAt(at, b)) }
        }.also { work.add(it.size) }
    }
}

// The keys of the meshes last named, the latest first, with how each was drawn, for a body drawn anew with a mesh drawn
// before: an edit makes the edited part's volumes it left as they were anew, each with the mesh it had. A few, each mesh
// held weakly: held, a drag's step meshes, and the GPU's packs of them, were kept till later steps pushed them out.
private var keysOfMeshes: List<Triple<Weak<BodyMesh>, Transform?, List<FaceKey>>> = emptyList()

private const val MESHES_KEPT = 8

/**
 * The faces of [mesh] as keys of body [id] drawn by [drawn], as named last for it so, else named, [work] counting each
 * face named.
 */
private fun keysNamed(id: String, mesh: BodyMesh, drawn: Transform?, own: Transform?, work: Work): List<FaceKey> {
    val kept = keysOfMeshes
    kept.firstOrNull { (named, by, keys) ->
        named.get() === mesh && by == drawn && (keys.isEmpty() || (keys.first().body == id && keys.first().own == own))
    }?.let { return it.third }
    return mesh.faces.map { FaceKey(id, it.face, drawn, own) }.also { keys ->
        work.add(keys.size)
        keysOfMeshes = (listOf(Triple(Weak(mesh), drawn, keys)) + kept.filter { it.first.get() != null }).take(MESHES_KEPT)
    }
}
