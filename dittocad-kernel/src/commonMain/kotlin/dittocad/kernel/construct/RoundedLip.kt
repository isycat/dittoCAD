package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// Where a floor round consumes the wall, the outside and the opposite lip give independent checks on its position.
internal class RoundedLip(private val body: Body, private val tolerance: Tolerance) {
    private val fit = tolerance.over(body)

    private class Support(val around: Set<Face>, val capRoll: Face, val floor: Face, val cap: Face)

    fun remove(pick: FaceName): Body? {
        val roll = body.faceOfName(pick) ?: return null
        if (roll.forward || roll.surface !is Cylinder) return null
        val support = supportOf(roll) ?: return null
        val chain = chainAcross(pick, support) ?: return null
        val made = sharpened(pick, support, chain) ?: return null
        val wall = made.faceOfName(pick) ?: return null
        val bridges = LipBridges(body, made, chain.toSet()).restored() ?: return null
        val inner = FaceName("${pick.value}.wall")
        if (made.faceCalled(inner) != null || wall.surface !is Plane) return null
        val restored = Face(wall.surface, wall.forward, wall.loops, inner, wall.origins)
        val result = carriedBody(made, bridges + (wall to listOf(restored)), emptyList())
        return result.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun supportOf(roll: Face): Support? {
        val around = body.facesBeside(roll)
        val rolls = around.filter { it.forward && it.surface is Cylinder }.takeIf { around.any { it.surface is Torus } }
        val capRoll = rolls?.singleOrNull() ?: return null
        val floor = around.singleOrNull { it.surface is Plane } ?: return null
        val cap = body.facesBeside(capRoll).singleOrNull { it.surface is Plane }
        return cap?.let { Support(around, capRoll, floor, it) }
    }

    /** The rounds that run across the consumed wall, one chain of them; none where nothing crosses it, null where they are not one chain. */
    private fun chainAcross(pick: FaceName, support: Support): Collection<FaceName>? {
        val across = support.around.filter { it !== support.capRoll && it !== support.floor && it.surface !is Torus }
        val chain = across.firstOrNull()?.let { Rounds.roundOf(body, it.name, tolerance)?.chain ?: return null }.orEmpty()
        return chain.takeIf { pick !in chain && across.all { it.name in chain } }
    }

    private fun sharpened(pick: FaceName, support: Support, chain: Collection<FaceName>): Body? {
        val lifted = chain.map { Rounds.roundOf(body, it, tolerance) ?: return null }
        val bare = if (lifted.isEmpty()) body else lift(lifted) ?: return null
        val sharp = LipOpening(bare, tolerance).restore(pick, support.floor.name, support.cap.name, support.capRoll.name) ?: return null
        return if (lifted.isEmpty()) sharp else replace(sharp, lifted)
    }

    private fun lift(chain: List<Round>): Body? = outcomeOf { liftLip(body, chain, tolerance) }.orNull()

    private fun replace(sharp: Body, chain: List<Round>): Body? = outcomeOf { putLip(sharp, body, chain, tolerance) }.orNull()
}

// A crossing roll can change both supports while keeping its two ends on the same pair of rolls.
internal class LipBridges(
    private val before: Body,
    private val after: Body,
    private val chain: Set<FaceName>,
    private val beside: (Face) -> Set<Face> = after::facesBeside,
) {
    fun restored(): Map<Face, List<Face>>? {
        val missing = chain.filter { after.faceOfName(it) == null }
        val bridges = missing.associate { bridged(it) ?: return null }
        return bridges.takeIf { it.size == missing.size }
    }

    private fun bridged(name: FaceName): Pair<Face, List<Face>>? {
        val original = before.faceOfName(name) ?: return null
        val (first, last) = before.facesBeside(original).filter { it.name in chain }.takeIf { it.size == 2 } ?: return null
        val one = after.faceOfName(first.name) ?: return null
        val other = after.faceOfName(last.name) ?: return null
        val bridge = beside(one).intersect(beside(other)).singleOrNull { before.faceOfName(it.name) == null } ?: return null
        return bridge to listOf(Face(bridge.surface, bridge.forward, bridge.loops, name, original.origins))
    }
}

private class LipOpening(private val body: Body, private val tolerance: Tolerance) {
    private val fit = tolerance.over(body)

    fun restore(pick: FaceName, bottom: FaceName, ceiling: FaceName, edge: FaceName): Body? {
        val gap = body.faceOfName(pick) ?: return null
        val floor = body.faceOfName(bottom) ?: return null
        val cap = body.faceOfName(ceiling) ?: return null
        val lip = body.faceOfName(edge) ?: return null
        val run = runOf(gap, lip, floor, cap) ?: return null
        val ends = endsOf(run) ?: return null
        val shape = profile(run, ends.nose) ?: return null
        val cut = shape.cut(ends, fit) ?: return null
        val changed = flip(body, gap.name, ends.foot.name, cut.atFoot, cut.crossing) ?: return null
        val bare = flip(changed, gap.name, ends.end.name, cut.atEnd, cut.corner) ?: return null
        val edges = bare.faceOfName(bottom)?.edges ?: return null
        val spine = shape.path(fit) ?: return null
        val anew = edges.filterTo(mutableSetOf()) { e -> bare.facesOn(e).any { it.name == ends.end.name || it.name == ends.nose.name } }
        val move = LipMove(run, shape, cut, ends.nose.name, anew, spine)
        return outcomeOf { Resurfacing(bare, move, tolerance, anew = anew, began = Began(body)).result() }.orNull()
    }

    private fun runOf(gap: Face, lip: Face, floor: Face, cap: Face): LipRun? {
        val bend = body.facesBeside(gap).singleOrNull { it.surface is Torus } ?: return null
        val side = body.facesBeside(bend).singleOrNull { it.surface is Plane } ?: return null
        val base = body.facesBeside(bend).singleOrNull { it !== gap && it.surface is Cylinder } ?: return null
        val (rim, back) = body.facesBeside(lip) to body.facesBeside(side)
        val turn = body.facesBeside(bend).singleOrNull { it !== gap && it in rim } ?: return null
        val last = body.facesBeside(turn).singleOrNull { it !== bend && it in back }
        return last?.let { LipRun(gap, bend, lip, turn, it, LipWalls(side, base, floor, cap)) }
    }

    private fun endsOf(run: LipRun): LipEnds? {
        val around = body.facesBeside(run.gap)
        val end = around.singleOrNull { it !== run.floor && it.surface is Plane } ?: return null
        val nose = around.singleOrNull { it !== run.lip && it.forward && it.surface is Cylinder } ?: return null
        return around.singleOrNull { !it.forward && it.surface is Cylinder }?.let { LipEnds(end, nose, foot = it) }
    }

    private fun flip(part: Body, gap: FaceName, end: FaceName, one: Vec3, other: Vec3): Body? {
        val seam = part.faceOfName(gap)?.edges?.singleOrNull { edge -> part.facesOn(edge).any { it.name == end } } ?: return null
        val placed = { faces: List<Face>, _: Edge -> (if (end in faces.map(Face::name)) one else other).let { it to it } }
        return outcomeOf { EdgeFlips(part, listOf(seam), placed, tolerance).result() }.orNull()
    }

    private fun profile(run: LipRun, nose: Face): LipProfile? {
        val front = body.facesBeside(nose)
        val outside = body.facesBeside(run.cap).singleOrNull { it.surface is Plane && it in front } ?: return null
        val ends = body.facesBeside(outside)
        val along = body.facesBeside(run.last).singleOrNull { it !== run.cap && it.surface is Plane && it in ends } ?: return null
        return run.profile(along, outside, fit)
    }
}

/** The faces the consumed wall ends at: the plane across it, the round at the lip's end and the one at the floor's. */
internal class LipEnds(val end: Face, val nose: Face, val foot: Face)

internal class LipPlanes(val floor: Plane, val cap: Plane, val wall: Plane) {
    /** Whether [roll], the floor and the cap all run along [x], the floor and the cap across the wall. */
    fun runAlong(x: Vec3, roll: Cylinder, fit: Tolerance): Boolean {
        val up = x cross wall.frame.z
        val along = (x cross roll.frame.z).length <= fit.angular && listOf(floor, cap).all { abs(x dot it.frame.z) <= fit.angular }
        return along && listOf(floor, cap).all { abs(up dot it.frame.z) > fit.angular }
    }

    fun rimOn(roll: Cylinder, fit: Tolerance): Boolean {
        val rim = (intersect(cap, wall, fit) as? SurfaceIntersection.Curves)?.curves?.singleOrNull() as? Line
        return rim != null && abs(roll.signedDistance(rim.origin)) <= fit.linear
    }
}

private class LipWalls(val side: Face, val base: Face, val floor: Face, val cap: Face)

private class LipRun(val gap: Face, val bend: Face, val lip: Face, val turn: Face, val last: Face, walls: LipWalls) {
    val side = walls.side
    val base = walls.base
    val floor = walls.floor
    val cap = walls.cap

    fun profile(along: Face, outside: Face, fit: Tolerance): LipProfile? {
        val bottom = floor.oriented() ?: return null
        val top = cap.oriented() ?: return null
        val x = side.oriented()?.frame?.z ?: return null
        val outer = outside.oriented() ?: return null
        val rail = along.oriented() ?: return null
        if ((x + rail.frame.z).length > fit.angular || abs(x dot outer.frame.z) > fit.angular) return null
        val roll = gap.surface as? Cylinder ?: return null
        val width = -rail.signedDistance((side.surface as Plane).frame.origin)
        if (width <= fit.linear) return null
        val wall = Plane(outer.frame.copy(origin = outer.frame.origin - outer.frame.z * width))
        return measured(LipPlanes(bottom, top, wall), roll, fit)
    }

    private fun measured(planes: LipPlanes, roll: Cylinder, fit: Tolerance): LipProfile? {
        val x = side.oriented()?.frame?.z ?: return null
        val joint = bend.surface as? Torus ?: return null
        val size = (lip.surface as? Cylinder)?.radius ?: return null
        val upright = base.surface as? Cylinder ?: return null
        val across = last.surface as? Cylinder ?: return null
        if (abs(across.radius - size) > fit.linear || abs(joint.minor - upright.radius) > fit.linear) return null
        if (!planes.runAlong(x, roll, fit) || !planes.rimOn(roll, fit)) return null
        val pivot = joint.frame.origin
        if (abs(((pivot - (side.surface as Plane).frame.origin) dot x) - joint.minor) > fit.linear) return null
        val profile = LipProfile(planes, x, pivot, joint.minor, size)
        return profile.takeIf { it.fits(across, upright, fit) }
    }

    private fun Face.oriented(): Plane? {
        val p = surface as? Plane ?: return null
        return if (forward) p else Plane(p.frame.copy(y = -p.frame.y))
    }
}

internal class LipCut(val atFoot: Vec3, val crossing: Vec3, val atEnd: Vec3, val corner: Vec3, val tip: Vec3)

internal class LipProfile(planes: LipPlanes, val x: Vec3, pivot: Vec3, private val radius: Double, val size: Double) {
    private val floor = planes.floor
    val cap = planes.cap
    val wall = planes.wall
    private val y = wall.frame.z
    private val n = floor.frame.z
    val z = (x cross y).normalized().let { if ((it dot n) > 0) it else -it }
    private val origin = pivot - y * wall.signedDistance(pivot)
    private val axis = origin - y * radius
    val upright = Cylinder(Frame.fromZ(axis, z), radius)
    private val offset = Plane(cap.frame.copy(origin = cap.frame.origin - cap.frame.z * size))

    private fun Plane.above(p: Vec3) = p - z * (signedDistance(p) / (frame.z dot z))

    val start = offset.above(origin + y * size)
    val finish = offset.above(axis - x * (radius + size))
    val side = start - y * size
    val roof = start + cap.frame.z * size
    val base = floor.above(origin)
    val bottom = floor.above(axis) + z * (radius / (n dot z))
    private val slope = y - z * ((1.0 + (n dot y)) / (n dot z))
    val mitre = Ellipse(Frame(bottom, slope.normalized(), -x), radius * slope.length, radius)

    fun fits(across: Cylinder, foot: Cylinder, fit: Tolerance): Boolean =
        across.frame.offAxis(finish) <= fit.linear && foot.frame.offAxis(bottom) <= fit.linear &&
            (across.frame.z cross (cap.frame.z cross x).normalized()).length <= fit.angular &&
            abs(foot.signedDistance(base)) <= fit.linear

    fun path(fit: Tolerance): Ellipse? = (intersect(upright.copy(radius = radius + size), offset, fit) as? SurfaceIntersection.Curves)
        ?.curves?.singleOrNull() as? Ellipse

    fun cut(ends: LipEnds, fit: Tolerance): LipCut? {
        val plane = ends.end.surface as? Plane ?: return null
        val round = ends.nose.surface as? Cylinder ?: return null
        val root = ends.foot.surface as? Cylinder ?: return null
        if (!crossedBy(plane, round, fit)) return null
        val front = section(round, side) ?: return null
        val tip = section(round, roof) ?: return null
        val normal = plane.frame.z
        fun meet(p: Vec3, along: Vec3) = floor.above(p - along * (plane.signedDistance(p) / (normal dot along)))
        val centre = round.frame.origin
        val tangent = floor.above(centre - normal * plane.signedDistance(centre))
        val atFoot = meet(root.frame.origin, y)
        val inTurn = ((tangent - front) dot x) > 0 && ((atFoot - tangent) dot x) > 0 && ((front - origin) dot x) > 0
        return if (inTurn) LipCut(atFoot, meet(origin, x), tangent, floor.above(front), tip) else null
    }

    /** Whether [plane] stands up across the wall, touching the upright [round]. */
    private fun crossedBy(plane: Plane, round: Cylinder, fit: Tolerance): Boolean {
        val normal = plane.frame.z
        val upright = (z cross round.frame.z).length <= fit.angular && abs(z dot normal) <= fit.angular
        return upright && abs(x dot normal) > fit.angular && abs(y dot normal) > fit.angular &&
            abs(abs(plane.signedDistance(round.frame.origin)) - round.radius) <= fit.linear
    }

    private fun section(round: Cylinder, p: Vec3): Vec3? {
        val away = round.frame.origin - p
        val square = round.radius * round.radius - (away dot y) * (away dot y)
        return if (square <= 0.0) null else p + x * ((away dot x) - sqrt(square))
    }
}

private class LipMove(
    run: LipRun,
    private val shape: LipProfile,
    cut: LipCut,
    nose: FaceName,
    private val anew: Set<Edge>,
    spine: Ellipse,
) : SurfaceMove by Unrounding(emptySet(), emptySet()) {
    private val inside = setOf(run.gap.name, run.bend.name)
    private val surfaces = mapOf(
        run.gap.name to shape.wall,
        run.bend.name to shape.upright,
        run.lip.name to Cylinder(Frame.fromZ(shape.start, shape.x), shape.size),
        run.turn.name to Pipe(spine, shape.size, shape.cap, -PI),
    )

    private val points = with(shape) {
        mapOf(
            setOf(run.bend.name, run.side.name, run.base.name) to bottom - x * upright.radius,
            setOf(run.bend.name, run.gap.name, run.floor.name, run.base.name) to base,
            setOf(run.turn.name, run.lip.name, run.gap.name, run.bend.name) to side,
            setOf(run.turn.name, run.lip.name, run.cap.name) to roof,
            setOf(run.turn.name, run.last.name, run.side.name, run.bend.name) to finish + x * size,
            setOf(run.turn.name, run.last.name, run.cap.name) to finish + cap.frame.z * size,
            setOf(nose, run.gap.name, run.floor.name) to cut.corner,
            setOf(nose, run.gap.name, run.lip.name) to side + x * ((cut.corner - side) dot x),
            setOf(nose, run.lip.name, run.cap.name) to cut.tip,
        )
    }

    private val lines = with(shape) {
        mapOf(
            setOf(run.gap.name, run.bend.name) to Line(base, z),
            setOf(run.bend.name, run.side.name) to Line(bottom - x * upright.radius, z),
            setOf(run.gap.name, nose) to Line(cut.corner, z),
            setOf(run.gap.name, run.lip.name) to Line(side, x),
            setOf(run.cap.name, run.lip.name) to Line(roof, x),
        )
    }

    private val arcs = with(shape) {
        mapOf<Set<FaceName>, (Vec3, Vec3) -> Curve>(
            setOf(run.turn.name, run.lip.name) to { a, b -> section(start, a, b) },
            setOf(run.turn.name, run.last.name) to { a, b -> section(finish, a, b) },
            setOf(run.bend.name, run.base.name) to { a, b -> mitre.short(a, b) },
            setOf(run.turn.name, run.cap.name) to { a, b -> ContactCurve(spine.short(a, b), cap) },
            setOf(run.turn.name, run.bend.name) to { a, b -> ContactCurve(spine.short(a, b), upright) },
        )
    }

    override fun surfaceOf(face: Face): Surface = surfaces[face.name] ?: face.surface

    override fun forwardOf(face: Face): Boolean = if (face.name in surfaces) face.name !in inside else face.forward

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
        edge.curve.takeUnless { a.name in surfaces || b.name in surfaces || edge in anew }

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = points[faces.mapTo(mutableSetOf()) { it.name }]

    override fun goneAlike(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? {
        val names = setOf(a.name, b.name)
        return lines[names] ?: arcs[names]?.invoke(start, end)
    }

    private fun section(p: Vec3, a: Vec3, b: Vec3): Circle = Circle(Frame.fromZ(p, ((a - p) cross (b - p)).normalized()), shape.size)

    private fun Ellipse.short(a: Vec3, b: Vec3): Ellipse =
        if ((derivative(parameter(a)) dot (b - a)) >= 0.0) this else copy(frame = frame.copy(y = -frame.y))
}
