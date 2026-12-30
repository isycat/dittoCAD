package dittocad.kernel.boolean

import dittocad.kernel.geometry.Bow
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Follow
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.MEETINGS_KEPT
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Recent
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.perThread
import dittocad.kernel.geometry.remembered
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

// The index names the original asks. Traces stay in the thread's ordinary meeting cache.
private val easedAsks = perThread { Recent<EasedAsk, Meet>(MEETINGS_KEPT) }

internal fun Surface.isEasedPipe(): Boolean = this is Pipe && spine is EasedSpine

internal class EasedMeetings(private val tolerance: Tolerance, private val strays: Map<Edge, Double>) {
    fun meeting(ask: Meet, first: Face, second: Face, follow: Follow?, find: () -> SurfaceIntersection): SurfaceIntersection {
        val firstPipe = ask.a.isEasedPipe()
        val pipe = (if (firstPipe) ask.a else ask.b) as? Pipe ?: return find()
        val path = pipe.spine as? EasedSpine ?: return find()
        val key = EasedAsk(
            Canal(Spine(path), pipe.radius, pipe.reference, pipe.seam, pipe.rate, pipe.law),
            if (firstPipe) ask.b else ask.a,
            firstPipe,
            boundary(first) to boundary(second),
            Search(ask, tolerance, follow),
        )
        val index = easedAsks.get()
        val made = index[key]?.let { previous -> reused(previous, ask) }
        return made ?: find().also { if (it is SurfaceIntersection.Curves) index[key] = ask }
    }

    private fun reused(previous: Meet, ask: Meet): SurfaceIntersection? {
        val hits = (remembered(previous) as? SurfaceIntersection.Curves)?.takeIf { it.touching.isEmpty() } ?: return null
        if (previous.a === ask.a && previous.b === ask.b) return hits
        val contacts = mutableMapOf<Touch, Touch>()
        val curves = hits.curves.map { curve ->
            when (curve) {
                is IntersectionCurve -> curve.onto(previous, ask)
                is TouchingBranch -> curve.onto(previous, ask, contacts)
                else -> null
            } ?: return null
        }
        return hits.copy(curves = curves)
    }

    private fun IntersectionCurve.onto(previous: Meet, ask: Meet): IntersectionCurve? = when {
        first === previous.a && second === previous.b -> onto(ask.a, ask.b)
        first === previous.b && second === previous.a -> onto(ask.b, ask.a)
        else -> null
    }

    // Caps of branches leaving the same contact share its tangent plane.
    private fun TouchingBranch.onto(previous: Meet, ask: Meet, contacts: MutableMap<Touch, Touch>): TouchingBranch? {
        val moved = tail.onto(previous, ask) ?: return null
        if (tail.first !== first || tail.second !== second || !ownTouches()) return null
        fun on(point: Touch) = contacts.getOrPut(point) { Touch(moved.first, moved.second, point.point) }
        return TouchingBranch(moved.first, moved.second, start.onto(on(start.touch)), moved, end?.let { it.onto(on(it.touch)) })
    }

    private fun TouchingBranch.ownTouches(): Boolean =
        listOfNotNull(start, end).all { it.touch.first === first && it.touch.second === second }

    private fun boundary(face: Face) = Boundary(
        face.forward,
        face.isTile,
        face.extent,
        face.loops.map { loop ->
            loop.coedges.map { use ->
                val edge = use.edge
                val contact = edge.curve as? ContactCurve
                val path = contact?.spine as? EasedSpine
                val rail = if (path == null) Rail.Original(edge.curve) else Rail.Contact(Spine(path), contact.surface)
                Use(rail, edge.start to edge.end, edge.startVertex.position to edge.endVertex.position, use.forward, strays[edge])
            }
        },
    )
}

private data class EasedAsk(
    val pipe: Canal,
    val other: Surface,
    val firstPipe: Boolean,
    val cuts: Pair<Boundary, Boundary>,
    val search: Search,
)

private data class Search(
    val meeting: Tolerance,
    val cells: Tolerance,
    val region: Aabb?,
    val past: Double?,
    val ends: Pair<List<Vec3>, Double>,
    val follow: Pair<List<Vec3>, Boolean>?,
) {
    constructor(ask: Meet, tolerance: Tolerance, follow: Follow?) : this(
        ask.tolerance.apartFromEdit,
        tolerance.apartFromEdit,
        ask.region,
        ask.past,
        ask.ends to ask.followedPast,
        follow?.let { it.stops to it.onlyOnRails },
    )
}

private data class Canal(val path: Spine, val radius: Double, val reference: Surface, val seam: Double, val rate: Double, val law: Easing?)

private data class Spine(
    val base: Curve,
    val lift: Vec3,
    val spread: Double,
    val size: Easing,
    val span: Pair<Double, Double>,
    val bow: Bow?,
) {
    constructor(path: EasedSpine) : this(
        path.base,
        path.lift,
        path.spread,
        path.size,
        path.span.start to path.span.endInclusive,
        path.bow,
    )
}

private data class Boundary(val forward: Boolean, val tile: Boolean, val extent: Aabb, val loops: List<List<Use>>)

private data class Use(
    val rail: Rail,
    val span: Pair<Double, Double>,
    val ends: Pair<Vec3, Vec3>,
    val forward: Boolean,
    val stray: Double?,
)

private sealed interface Rail {
    data class Original(val curve: Curve) : Rail
    data class Contact(val path: Spine, val surface: Surface) : Rail
}
