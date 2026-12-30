package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Basis
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.geometry.startingAt
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The roles of the faces a loft makes; a face is named `<prefix>.<role>`. */
object LoftRoles {
    const val START = "start"
    const val END = "end"

    /** The side spanning from piece [piece] of loop [loop] across stretch [stretch] (0 for one continuous surface). */
    fun side(loop: Int, piece: Int, stretch: Int = 0): String =
        if (stretch == 0) ExtrusionRoles.side(loop, piece) else "${ExtrusionRoles.side(loop, piece)}.leg$stretch"
}

/** How a loft leaves or arrives at an end section. */
sealed interface LoftEnd {
    /** Natural / free end condition determined by the sections themselves. */
    data object Free : LoftEnd

    /** Tangent normal to the section plane, scaled by [magnitude] times the section spacing. */
    data class Normal(val magnitude: Double = 1.0) : LoftEnd
}

/** One station a loft passes through: a planar [Profile] placed on a [Frame], or a single [Point] apex at either end. */
sealed interface LoftSection {
    val isFinite: Boolean

    /** [profile], drawn in [frame]'s xy plane. */
    data class Planar(val profile: Profile, val frame: Frame) : LoftSection {
        override val isFinite: Boolean
            get() = profile.loops.all { it.isFinite } &&
                frame.origin.isFinite && frame.x.isFinite && frame.y.isFinite && frame.z.isFinite
    }

    /** A single apex point, valid as the first or last section of a loft. */
    data class Point(val position: Vec3) : LoftSection {
        override val isFinite: Boolean get() = position.isFinite
    }

    companion object {
        /** A planar section extracted directly from a flat [face] of a body (outer loop and holes). */
        fun fromFace(face: Face, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Planar> =
            when (val out = Prisms.outline(face, tolerance)) {
                is Outcome.Done -> Outcome.Done(Planar(out.value.second, out.value.first))
                is Outcome.Failed -> out
            }
    }
}

/**
 * Exact B-rep lofting through an ordered list of closed planar sections (and optional end apex points): analytic
 * cylinders, cones and planes where exact, general clamped NURBS tensor-product skinning otherwise, with twist-free
 * seam alignment, automatic segment-count compatibility, end tangency and multi-loop through-holes.
 */
object Lofts {
    fun loft(
        sections: List<LoftSection>,
        name: String,
        ruled: Boolean = false,
        startEnd: LoftEnd = LoftEnd.Free,
        finishEnd: LoftEnd = LoftEnd.Free,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf {
        val cleaned = validateAndClean(sections, startEnd, finishEnd, tolerance)
        val oriented = orientSections(cleaned, tolerance)
        val spec = LoftSpec(name, ruled, startEnd, finishEnd, tolerance)
        buildLoft(oriented, spec)
    }

    private fun validateAndClean(
        sections: List<LoftSection>,
        startEnd: LoftEnd,
        finishEnd: LoftEnd,
        tolerance: Tolerance,
    ): List<LoftSection> {
        if (sections.size < 2) fail(FailureKind.INVALID_INPUT, "a loft needs at least two sections")
        if (sections.any { !it.isFinite }) {
            fail(FailureKind.INVALID_INPUT, "a loft's section contains a non-finite coordinate or size")
        }
        if (sections.drop(1).dropLast(1).any { it is LoftSection.Point }) {
            fail(FailureKind.INVALID_INPUT, "a point apex can only be the first or last section of a loft")
        }
        if (sections.none { it is LoftSection.Planar }) {
            fail(FailureKind.INVALID_INPUT, "a loft needs at least one planar profile section")
        }
        validateEnd(startEnd, sections.first(), "start")
        validateEnd(finishEnd, sections.last(), "end")
        return sections.mapIndexed { idx, section ->
            when (section) {
                is LoftSection.Point -> section
                is LoftSection.Planar -> LoftSection.Planar(cleanProfile(section.profile, idx, tolerance), section.frame)
            }
        }
    }

    private fun validateEnd(end: LoftEnd, section: LoftSection, label: String) {
        if (end !is LoftEnd.Normal) return
        if (!end.magnitude.isFinite() || end.magnitude <= 0.0) {
            fail(FailureKind.INVALID_INPUT, "a loft's $label tangent magnitude must be a positive finite number")
        }
        if (section !is LoftSection.Planar) {
            fail(FailureKind.INVALID_INPUT, "a loft's $label normal tangency requires a planar profile at that end")
        }
    }

    private fun cleanProfile(profile: Profile, sectionIndex: Int, tolerance: Tolerance): Profile {
        val cleanedOuter = cleanLoop(profile.outer, sectionIndex, 0, tolerance)
            ?: fail(FailureKind.INVALID_INPUT, "section $sectionIndex outer loop has a zero-length piece or invalid radius")
        val cleanedHoles = profile.holes.mapIndexedNotNull { i, h -> cleanLoop(h, sectionIndex, i + 1, tolerance) }
        return Profile(cleanedOuter, cleanedHoles)
    }

    private fun cleanLoop(loop: ProfileLoop, sectionIndex: Int, loopIndex: Int, tolerance: Tolerance): ProfileLoop? = when (loop) {
        is ProfileLoop.Round -> loop.takeIf { it.radius > tolerance.linear }
        is ProfileLoop.Path -> cleanPathLoop(loop, sectionIndex, loopIndex, tolerance)
    }

    /** Drops micro-segments from real STEP cross-sections while refusing genuinely degenerate paths. */
    private fun cleanPathLoop(loop: ProfileLoop.Path, sectionIndex: Int, loopIndex: Int, tolerance: Tolerance): ProfileLoop.Path? {
        val res = tolerance.linear
        if (loop.pieces.size == 1) return cleanSinglePiecePath(loop, res)
        val kept = mutableListOf<Pair<Vec2, Segment>>()
        var curStart = loop.start
        for ((_, seg) in loop.pieces) {
            if (segmentChordOrLength(curStart, seg) <= res) continue
            val repaired = repairSegment(curStart, seg, res)
            kept.add(curStart to repaired)
            curStart = repaired.end
        }
        if (kept.isEmpty()) {
            if (loopIndex == 0) {
                fail(FailureKind.INVALID_INPUT, "section $sectionIndex loop $loopIndex has zero total length")
            }
            return null
        }
        val firstStart = kept.first().first
        val lastEntry = kept.last()
        if (lastEntry.second.end.distanceTo(firstStart) > res) {
            kept[kept.lastIndex] = lastEntry.first to reEndSegment(lastEntry.first, lastEntry.second, firstStart)
        }
        val totalLen = kept.sumOf { (f, s) -> segmentChordOrLength(f, s) }
        return ProfileLoop.Path(firstStart, kept.map { it.second }).takeIf { totalLen > res }
    }

    private fun cleanSinglePiecePath(loop: ProfileLoop.Path, res: Double): ProfileLoop.Path? {
        val (from, seg) = loop.pieces.single()
        val degenerate = (seg is Segment.LineTo && from.distanceTo(seg.end) <= res) ||
            (seg is Segment.CurveTo && seg.curve.points.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) } <= res)
        return if (degenerate) null else loop
    }

    private fun segmentChordOrLength(from: Vec2, seg: Segment): Double = when (seg) {
        is Segment.LineTo -> from.distanceTo(seg.end)
        is Segment.ArcTo -> abs(seg.sweep(from)) * from.distanceTo(seg.centre)
        is Segment.CurveTo -> seg.curve.points.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }
    }

    private fun repairSegment(from: Vec2, seg: Segment, res: Double): Segment {
        val third = 3.0
        return when (seg) {
            is Segment.ArcTo -> {
                val r0 = from.distanceTo(seg.centre)
                val r1 = seg.end.distanceTo(seg.centre)
                if (abs(r0 - r1) <= res) {
                    seg
                } else if (from.distanceTo(seg.end) <= res * 2.0) {
                    Segment.LineTo(seg.end)
                } else {
                    val t0 = arcUnitTangent(from, seg.centre, seg.counterclockwise)
                    val t1 = arcUnitTangent(seg.end, seg.centre, seg.counterclockwise)
                    val chord = from.distanceTo(seg.end)
                    val step = chord / third
                    val p0 = Vec3(from.x, from.y, 0.0)
                    val p3 = Vec3(seg.end.x, seg.end.y, 0.0)
                    val p1 = p0 + Vec3(t0.x, t0.y, 0.0) * step
                    val p2 = p3 - Vec3(t1.x, t1.y, 0.0) * step
                    val cubicDegree = 3
                    val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
                    Segment.CurveTo(seg.end, BSplineCurve(cubicDegree, knots, listOf(p0, p1, p2, p3)))
                }
            }
            else -> seg
        }
    }

    private fun arcUnitTangent(at: Vec2, centre: Vec2, ccw: Boolean): Vec2 {
        val radial = at - centre
        val len = radial.length
        if (len == 0.0) return Vec2(1.0, 0.0)
        val u = radial * (1.0 / len)
        return if (ccw) Vec2(-u.y, u.x) else Vec2(u.y, -u.x)
    }

    private fun reEndSegment(from: Vec2, seg: Segment, newEnd: Vec2): Segment = when (seg) {
        is Segment.LineTo -> Segment.LineTo(newEnd)
        is Segment.ArcTo -> repairSegment(from, seg.copy(end = newEnd), Tolerance.DEFAULT.linear)
        is Segment.CurveTo -> {
            val pts = seg.curve.points.dropLast(1) + Vec3(newEnd.x, newEnd.y, 0.0)
            Segment.CurveTo(newEnd, seg.curve.copy(points = pts))
        }
    }

    private fun buildLoft(sections: List<OrientedSection>, spec: LoftSpec): Body {
        val hasPoint = sections.any { it is OrientedSection.Apex }
        val planars = sections.filterIsInstance<OrientedSection.Planar>()
        val holeCounts = planars.map { it.holes.size }.distinct()
        val withHoles = !hasPoint && holeCounts.size == 1 && holeCounts.first() > 0
        if (!withHoles) {
            return buildSingleSkinSolid(sections.map { it.outerOnly() }, spec, loopIndex = 0)
        }
        val holeGroups = pairHolesAcrossSections(planars)
        val direct = tryDirectHollowLoft(sections, holeGroups, spec)
            ?: if (sections.size >= 3 && !spec.ruled) {
                tryDirectHollowLoft(sections, holeGroups, spec.copy(monotone = true))
            } else {
                null
            }
        return direct ?: buildBooleanHollowLoft(sections, holeGroups, spec)
    }

    private fun tryDirectHollowLoft(sections: List<OrientedSection>, holeGroups: List<List<OrientedLoop>>, spec: LoftSpec): Body? {
        val outerBuilt = buildSkin(sections.map { it.outerOnly() }, spec, loopIndex = 0, allowOneToOne = true)
            ?: return null
        val holesBuilt = holeGroups.mapIndexed { idx, group ->
            buildSkin(group.map { OrientedRing.Loop(it) }, spec, loopIndex = idx + 1, allowOneToOne = true) ?: return null
        }
        val outerStart = outerBuilt.startLoop ?: return null
        val outerEnd = outerBuilt.endLoop ?: return null
        val holeStarts = holesBuilt.map { it.startLoop ?: return null }
        val holeEnds = holesBuilt.map { it.endLoop ?: return null }
        val startPlanar = sections.first() as OrientedSection.Planar
        val endPlanar = sections.last() as OrientedSection.Planar
        val startName = FaceName("${spec.name}.${LoftRoles.START}")
        val endName = FaceName("${spec.name}.${LoftRoles.END}")
        val startCap = buildPlanarCap(startPlanar.frame, false, listOf(outerStart) + holeStarts, startName)
        val endCap = buildPlanarCap(endPlanar.frame, true, listOf(outerEnd) + holeEnds, endName)
        val body = Body(listOf(startCap, endCap) + outerBuilt.sides + holesBuilt.flatMap { it.sides })
        return body.takeIf { isSoundSolid(it, spec.tolerance) }
    }

    private fun buildBooleanHollowLoft(sections: List<OrientedSection>, holeGroups: List<List<OrientedLoop>>, spec: LoftSpec): Body {
        var solid = buildSingleSkinSolid(sections.map { it.outerOnly() }, spec, loopIndex = 0)
        holeGroups.forEachIndexed { idx, group ->
            val holeSections = group.map { OrientedRing.Loop(it.reversed(spec.tolerance)) }
            val holeSolid = buildSingleSkinSolid(holeSections, spec.copy(name = "${spec.name}.hole${idx + 1}"), loopIndex = 0)
            solid = when (val cut = Booleans.subtract(solid, holeSolid, spec.tolerance)) {
                is Outcome.Done -> cut.value
                is Outcome.Failed -> fail(cut.failure.kind, cut.failure.said, cut.failure.at, cut.failure.faces, cut.failure.fix)
            }
        }
        return requireSound(solid, spec.tolerance)
    }

    private fun buildSingleSkinSolid(rings: List<OrientedRing>, spec: LoftSpec, loopIndex: Int): Body {
        val tryMonotone = rings.size >= 3 && !spec.ruled
        var firstBuilt: Body? = null
        var fallbackSound: Body? = null
        for ((attemptSpec, oneToOne, allowSmoothClosed) in skinAttempts(spec, tryMonotone)) {
            val built = buildSkin(rings, attemptSpec, loopIndex, allowOneToOne = oneToOne, allowSmoothClosed = allowSmoothClosed)
                ?.let { assembleSolid(rings, it, attemptSpec.name) }
                ?: continue
            if (isSoundSolid(built, attemptSpec.tolerance)) {
                if (!tryMonotone || attemptSpec.monotone || !hasCapOvershoot(built, rings, attemptSpec.tolerance)) return built
                if (fallbackSound == null) fallbackSound = built
            }
            if (firstBuilt == null) firstBuilt = built
        }
        if (fallbackSound != null) return fallbackSound
        val candidate = firstBuilt ?: fail(
            FailureKind.INVALID_RESULT,
            "the loft skin could not be constructed from the given sections",
        )
        return requireSound(candidate, spec.tolerance)
    }

    private fun skinAttempts(spec: LoftSpec, tryMonotone: Boolean): List<Triple<LoftSpec, Boolean, Boolean>> {
        val specs = if (tryMonotone) listOf(spec, spec.copy(monotone = true)) else listOf(spec)
        return listOf(true to true, false to true, false to false).flatMap { (oneToOne, smoothClosed) ->
            specs.map { Triple(it, oneToOne, smoothClosed) }
        }
    }

    private fun assembleSolid(rings: List<OrientedRing>, skin: BuiltSkin, name: String): Body {
        val caps = buildList {
            val start = rings.first()
            if (start is OrientedRing.Loop && skin.startLoop != null) {
                add(buildPlanarCap(start.loop.frame, false, listOf(skin.startLoop), FaceName("$name.${LoftRoles.START}")))
            }
            val end = rings.last()
            if (end is OrientedRing.Loop && skin.endLoop != null) {
                add(buildPlanarCap(end.loop.frame, true, listOf(skin.endLoop), FaceName("$name.${LoftRoles.END}")))
            }
        }
        return Body(caps + skin.sides)
    }

    private fun buildPlanarCap(frame: Frame, forward: Boolean, loops: List<Loop>, name: FaceName): Face =
        Face(Plane(frame), forward = forward, if (forward) loops else loops.map(Loop::reversed), name)

    private fun isSoundSolid(body: Body, tolerance: Tolerance): Boolean {
        if (body.isEmpty) return false
        val minVol = tolerance.linear * tolerance.linear * tolerance.linear
        return BodyCheck.findings(body, tolerance).isEmpty() && MassProperties.of(body).volume > minVol
    }

    private fun requireSound(body: Body, tolerance: Tolerance): Body {
        val findings = BodyCheck.findings(body, tolerance)
        if (findings.isNotEmpty()) {
            fail(
                FailureKind.INVALID_RESULT,
                "the loft produced an invalid solid: ${findings.joinToString("; ") { it.message }}",
                at = findings.mapNotNull { it.at },
                faces = findings.flatMap { it.faces },
            )
        }
        val minVol = tolerance.linear * tolerance.linear * tolerance.linear
        if (MassProperties.of(body).volume <= minVol) {
            fail(FailureKind.INVALID_RESULT, "the loft encloses no positive volume")
        }
        return body
    }
}

private data class LoftSpec(
    val name: String,
    val ruled: Boolean,
    val startEnd: LoftEnd,
    val finishEnd: LoftEnd,
    val tolerance: Tolerance,
    val monotone: Boolean = false,
)

private data class LoopVSchedule(
    val params: List<Double>,
    val totalChord: Double,
    val degreeV: Int,
    val knotsV: List<Double>,
    val matrix: Array<DoubleArray>?,
)

private data class SegmentedGrid(
    val aligned: List<List<LoopPiece>>,
    val frames: List<Frame>,
    val vertices: List<List<Vertex>>,
    val sectionEdges: List<List<Coedge>>,
)

private data class SkinSolveInput(
    val curves: List<BSplineCurve>,
    val frames: List<Frame>,
    val schedule: LoopVSchedule,
    val startMag: Double?,
    val endMag: Double?,
)

private sealed interface OrientedSection {
    val center: Vec3

    data class Planar(val frame: Frame, val outer: OrientedLoop, val holes: List<OrientedLoop>) : OrientedSection {
        override val center: Vec3 get() = outer.center
    }

    data class Apex(val position: Vec3) : OrientedSection {
        override val center: Vec3 get() = position
    }

    fun outerOnly(): OrientedRing = when (this) {
        is Planar -> OrientedRing.Loop(outer)
        is Apex -> OrientedRing.Apex(position)
    }
}

private sealed interface OrientedRing {
    val center: Vec3

    data class Loop(val loop: OrientedLoop) : OrientedRing {
        override val center: Vec3 get() = loop.center
    }

    data class Apex(val position: Vec3) : OrientedRing {
        override val center: Vec3 get() = position
    }
}

private data class OrientedLoop(
    val frame: Frame,
    val raw: ProfileLoop,
    val pieces: List<LoopPiece>,
    val center: Vec3,
    val totalLength: Double,
    val isSmoothClosed: Boolean,
    val smoothClosedPiece: LoopPiece?,
) {
    fun reversed(tolerance: Tolerance): OrientedLoop = buildOrientedLoop(frame, raw.reversed(), tolerance)
}

private data class LoopPiece(
    val curve: Curve,
    val start: Double,
    val end: Double,
    val forward: Boolean,
    val spline: BSplineCurve,
    val length: Double,
    val isStraight: Boolean,
) {
    private val arcMap: ArcLengthMap by lazy { ArcLengthMap(spline) }

    val startPoint: Vec3 get() = curve.point(if (forward) start else end)
    val endPoint: Vec3 get() = curve.point(if (forward) end else start)

    fun startTangent(): Vec3 = curve.derivative(if (forward) start else end).let { if (forward) it else -it }.normalized()

    fun endTangent(): Vec3 = curve.derivative(if (forward) end else start).let { if (forward) it else -it }.normalized()

    fun parameterAt(lengthAlong: Double): Double = arcMap.parameterAt(lengthAlong)

    fun pointAtFraction(fraction: Double): Vec3 {
        val s = fraction.coerceIn(0.0, 1.0)
        return when (curve) {
            is Line, is Circle -> curve.point(if (forward) start + (end - start) * s else end - (end - start) * s)
            else -> spline.point(arcMap.parameterAt(s * length))
        }
    }

    fun unitTangentAtFraction(fraction: Double): Vec3 {
        val s = fraction.coerceIn(0.0, 1.0)
        val raw = when (curve) {
            is Line, is Circle -> curve.derivative(if (forward) start + (end - start) * s else end - (end - start) * s)
            else -> spline.derivative(arcMap.parameterAt(s * length))
        }
        return (if (forward || (curve !is Line && curve !is Circle)) raw else -raw).normalized()
    }

    fun makeEdge(vStart: Vertex, vEnd: Vertex): Coedge = if (forward) {
        Coedge(Edge(curve, start, end, vStart, vEnd), true)
    } else {
        Coedge(Edge(curve, start, end, vEnd, vStart), false)
    }
}

private class BuiltSkin(val startLoop: Loop?, val endLoop: Loop?, val sides: List<Face>)

/**
 * Detects Runge overshoot on 3+ section free lofts where the global spline bulges past a planar end cap or flares
 * outward nearly coplanar with it, signalling that shape-preserving monotone Hermite skinning should be used instead.
 */
private fun hasCapOvershoot(body: Body, rings: List<OrientedRing>, tolerance: Tolerance): Boolean {
    val startLoop = rings.first() as? OrientedRing.Loop
    val endLoop = rings.last() as? OrientedRing.Loop
    val startPlane = startLoop?.loop?.frame?.let { it.origin to (it.z * -1.0) }
    val endPlane = endLoop?.loop?.frame?.let { it.origin to it.z }
    val caps = body.faces.filter { it.name.value.endsWith(".${LoftRoles.START}") || it.name.value.endsWith(".${LoftRoles.END}") }
    val exceedsCap = body.faces.any { face ->
        val surf = face.surface as? BSplineSurface
        face !in caps && surf != null &&
            (pastCap(surf, startPlane, tolerance.linear) || pastCap(surf, endPlane, tolerance.linear))
    }
    return exceedsCap || hasOutwardCapFlare(body, caps)
}

private fun pastCap(surf: BSplineSurface, cap: Pair<Vec3, Vec3>?, tol: Double): Boolean {
    if (cap == null) return false
    val (origin, outward) = cap
    val samples = 8
    val u0 = surf.knotsU.first()
    val uSpan = surf.knotsU.last() - u0
    val v0 = surf.knotsV.first()
    val vSpan = surf.knotsV.last() - v0
    for (iu in 0..samples) {
        val u = u0 + uSpan * iu / samples
        for (iv in 1 until samples) {
            val p = surf.point(Vec2(u, v0 + vSpan * iv / samples))
            if (((p - origin) dot outward) > tol) return true
        }
    }
    return false
}

private fun hasOutwardCapFlare(body: Body, caps: List<Face>): Boolean {
    val flareShare = 36.0
    val flareSin = sin(TWO_PI / flareShare)
    val quarter = 0.25
    val half = 0.5
    val threeQuarters = 0.75
    val fractions = listOf(quarter, half, threeQuarters)
    return caps.any { cap ->
        cap.edges.any { edge ->
            val side = body.facesOf[edge].orEmpty().firstOrNull { it !== cap }
            side != null && side.surface is BSplineSurface && fractions.any { f ->
                val p = edge.curve.point(edge.start + (edge.end - edge.start) * f)
                val nCap = cap.normalAt(p)
                val nSide = side.normalAt(p)
                (nSide dot nCap) > 0.0 && (nSide cross nCap).length < flareSin
            }
        }
    }
}

private fun orientSections(sections: List<LoftSection>, tolerance: Tolerance): List<OrientedSection> {
    val rawCenters = sections.map { section ->
        when (section) {
            is LoftSection.Point -> section.position
            is LoftSection.Planar -> loopCentroid(section.profile.loops.first(), section.frame)
        }
    }
    var lastNormal: Vec3? = null
    return sections.mapIndexed { idx, section ->
        when (section) {
            is LoftSection.Point -> OrientedSection.Apex(section.position)
            is LoftSection.Planar -> {
                val progression = when {
                    idx == 0 -> rawCenters[1] - rawCenters[0]
                    idx == sections.lastIndex -> rawCenters[idx] - rawCenters[idx - 1]
                    else -> rawCenters[idx + 1] - rawCenters[idx - 1]
                }
                val dot = section.frame.z dot progression
                val flip = when {
                    abs(dot) > tolerance.linear -> dot < 0.0
                    lastNormal != null -> (section.frame.z dot lastNormal) < 0.0
                    else -> false
                }
                val alignedFrame = if (flip) Frame(section.frame.origin, section.frame.x, -section.frame.y) else section.frame
                val alignedProfile = if (flip) mirrorProfileY(section.profile) else section.profile
                lastNormal = alignedFrame.z
                val loops = alignedProfile.loops.map { buildOrientedLoop(alignedFrame, it, tolerance) }
                OrientedSection.Planar(alignedFrame, loops.first(), loops.drop(1))
            }
        }
    }
}

private fun mirrorProfileY(profile: Profile): Profile {
    fun flipLoop(loop: ProfileLoop): ProfileLoop = when (loop) {
        is ProfileLoop.Round -> ProfileLoop.Round(Vec2(loop.centre.x, -loop.centre.y), loop.radius, !loop.counterclockwise)
        is ProfileLoop.Path -> ProfileLoop.Path(
            Vec2(loop.start.x, -loop.start.y),
            loop.segments.map { seg ->
                when (seg) {
                    is Segment.LineTo -> Segment.LineTo(Vec2(seg.end.x, -seg.end.y))
                    is Segment.ArcTo -> Segment.ArcTo(
                        Vec2(seg.end.x, -seg.end.y),
                        Vec2(seg.centre.x, -seg.centre.y),
                        !seg.counterclockwise,
                    )
                    is Segment.CurveTo -> Segment.CurveTo(
                        Vec2(seg.end.x, -seg.end.y),
                        seg.curve.copy(points = seg.curve.points.map { Vec3(it.x, -it.y, it.z) }),
                    )
                }
            },
        )
    }
    return Profile(flipLoop(profile.outer), profile.holes.map(::flipLoop))
}

private fun loopCentroid(loop: ProfileLoop, frame: Frame): Vec3 = when (loop) {
    is ProfileLoop.Round -> frame.toWorld(Vec3(loop.centre.x, loop.centre.y, 0.0))
    is ProfileLoop.Path -> {
        val sampleCount = 8
        val pts = ArrayList<Vec2>(loop.segments.size * 2)
        var from = loop.start
        for (seg in loop.segments) {
            pts.addAll(sampleSegment2D(from, seg, sampleCount))
            from = seg.end
        }
        val areaEps = 1e-9
        val three = 3.0
        var area2 = 0.0
        var cx = 0.0
        var cy = 0.0
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            val cr = a.x * b.y - b.x * a.y
            area2 += cr
            cx += (a.x + b.x) * cr
            cy += (a.y + b.y) * cr
        }
        val local = if (abs(area2) > areaEps) {
            Vec2(cx / (three * area2), cy / (three * area2))
        } else {
            pts.fold(Vec2(0.0, 0.0)) { acc, p -> acc + p } * (1.0 / pts.size)
        }
        frame.toWorld(Vec3(local.x, local.y, 0.0))
    }
}

private fun sampleSegment2D(from: Vec2, seg: Segment, sampleCount: Int): List<Vec2> = when (seg) {
    is Segment.LineTo -> listOf(from, seg.end)
    is Segment.ArcTo -> {
        val r = from.distanceTo(seg.centre)
        val a0 = atan2(from.y - seg.centre.y, from.x - seg.centre.x)
        val sw = seg.sweep(from)
        (0..sampleCount).map { k ->
            val a = a0 + sw * k / sampleCount
            seg.centre + Vec2(cos(a), sin(a)) * r
        }
    }
    is Segment.CurveTo -> {
        val c = seg.curve
        (0..sampleCount).map { k ->
            val p = c.point(c.from + (c.to - c.from) * k / sampleCount)
            Vec2(p.x, p.y)
        }
    }
}

private fun buildOrientedLoop(frame: Frame, loop: ProfileLoop, tolerance: Tolerance): OrientedLoop {
    val world = { p: Vec2 -> frame.toWorld(Vec3(p.x, p.y, 0.0)) }
    val pieces = when (loop) {
        is ProfileLoop.Round -> {
            val origin = world(loop.centre)
            val circleFrame = if (loop.counterclockwise) Frame(origin, frame.x, frame.y) else Frame(origin, frame.x, -frame.y)
            val circle = Circle(circleFrame, loop.radius)
            val sp = normalizeKnotsToUnit(conicArc(origin, circleFrame.x * loop.radius, circleFrame.y * loop.radius, 0.0, TWO_PI))
            listOf(LoopPiece(circle, 0.0, TWO_PI, true, sp, TWO_PI * loop.radius, isStraight = false))
        }
        is ProfileLoop.Path -> {
            val built = ArrayList<LoopPiece>(loop.segments.size)
            var from = loop.start
            for (seg in loop.segments) {
                built.add(pieceFromSegment(frame, from, seg, world))
                from = seg.end
            }
            built
        }
    }
    val totalLength = pieces.sumOf { it.length }
    val smoothClosed = isLoopSmoothClosed(pieces, tolerance)
    val smoothPiece = if (smoothClosed) {
        if (pieces.size == 1) pieces.single() else buildArcLengthSmoothChain(pieces, tolerance)
    } else {
        null
    }
    return OrientedLoop(frame, loop, pieces, loopCentroid(loop, frame), totalLength, smoothClosed, smoothPiece)
}

private fun pieceFromSegment(frame: Frame, from: Vec2, seg: Segment, world: (Vec2) -> Vec3): LoopPiece = when (seg) {
    is Segment.LineTo -> {
        val p0 = world(from)
        val p1 = world(seg.end)
        val len = p0.distanceTo(p1)
        val line = Line(p0, (p1 - p0) / len)
        val sp = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(p0, p1))
        LoopPiece(line, 0.0, len, true, sp, len, isStraight = true)
    }
    is Segment.ArcTo -> {
        val origin = world(seg.centre)
        val radius = from.distanceTo(seg.centre)
        val circle = Circle(Frame(origin, frame.x, frame.y), radius)
        val begin = atan2(from.y - seg.centre.y, from.x - seg.centre.x)
        val sweep = seg.sweep(from)
        val (s, e, fwd) = if (sweep > 0.0) Triple(begin, begin + sweep, true) else Triple(begin + sweep, begin, false)
        val rawSpline = conicArc(origin, frame.x * radius, frame.y * radius, s, e).let { if (fwd) it else it.reversed() }
        val sp = normalizeKnotsToUnit(rawSpline)
        LoopPiece(circle, s, e, fwd, sp, abs(sweep) * radius, isStraight = false)
    }
    is Segment.CurveTo -> {
        val worldSpline = seg.curve.copy(points = seg.curve.points.map { world(Vec2(it.x, it.y)) })
        val clean = normalizeKnotsToUnit(clampCurve(worldSpline))
        val len = curveArcLength(clean)
        LoopPiece(clean, clean.from, clean.to, true, clean, len, isStraight = false)
    }
}

private fun g1AngularTol(tolerance: Tolerance): Double = max(tolerance.angular, max(tolerance.linear, sqrt(Tolerance.DEFAULT.linear)))

private fun isLoopSmoothClosed(pieces: List<LoopPiece>, tolerance: Tolerance): Boolean {
    if (pieces.isEmpty()) return false
    val singleCornerFree = pieces.all { p -> p.spline.corners(p.spline.from, p.spline.to).isEmpty() }
    if (!singleCornerFree) return false
    val g1Tol = g1AngularTol(tolerance)
    return pieces.indices.all { i ->
        val a = pieces[i].endTangent()
        val b = pieces[(i + 1) % pieces.size].startTangent()
        (a cross b).length <= g1Tol && (a dot b) > 0.0
    }
}

/**
 * Fits a G1-continuous chain of segments (such as a slot or filleted side) into one constant-speed cubic B-spline
 * parameterized by arc length, eliminating speed-ratio creases across G1 joins.
 */
private fun buildArcLengthSmoothChain(chain: List<LoopPiece>, tolerance: Tolerance): LoopPiece {
    val totalLen = chain.sumOf { it.length }
    val cum = DoubleArray(chain.size + 1).also { arr ->
        var acc = 0.0
        for (i in chain.indices) {
            arr[i] = acc
            acc += chain[i].length
        }
        arr[chain.size] = totalLen
    }
    val locate = { s: Double ->
        val clamped = s.coerceIn(0.0, totalLen)
        var lo = 0
        var hi = chain.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (clamped < cum[mid + 1]) hi = mid else lo = mid + 1
        }
        val span = cum[lo + 1] - cum[lo]
        lo to if (span > 0.0) (clamped - cum[lo]) / span else 0.0
    }
    val ptFn = { s: Double ->
        val (idx, local) = locate(s)
        chain[idx].pointAtFraction(local)
    }
    val tanFn = { s: Double ->
        val (idx, local) = locate(s)
        chain[idx].unitTangentAtFraction(local)
    }
    val breaks = (1 until chain.size).map { cum[it] }
    val tightFactor = 0.1
    val fitted = hermitesThrough(listOf(ptFn to tanFn), 0.0, totalLen, tolerance.linear * tightFactor, breaks).single()
    val norm = normalizeKnotsToUnit(fitted)
    return LoopPiece(norm, norm.from, norm.to, true, norm, totalLen, isStraight = false)
}

/** Merges consecutive G1-smooth pieces between actual sharp corners into smooth constant-speed chains. */
private fun mergeG1Chains(loop: OrientedLoop, tolerance: Tolerance): OrientedLoop {
    if (loop.pieces.size <= 1) return loop
    if (loop.isSmoothClosed && loop.smoothClosedPiece != null) {
        return loop.copy(pieces = listOf(loop.smoothClosedPiece))
    }
    val pieces = loop.pieces
    val n = pieces.size
    val g1Tol = g1AngularTol(tolerance)
    val sharpStarts = pieces.indices.filter { i ->
        val prev = pieces[(i + n - 1) % n]
        val cur = pieces[i]
        val tIn = prev.endTangent()
        val tOut = cur.startTangent()
        (tIn cross tOut).length > g1Tol || (tIn dot tOut) <= 0.0
    }
    if (sharpStarts.isEmpty()) {
        val merged = buildArcLengthSmoothChain(pieces, tolerance)
        return loop.copy(pieces = listOf(merged), isSmoothClosed = true, smoothClosedPiece = merged)
    }
    if (sharpStarts.size == n) return loop
    val mergedPieces = sharpStarts.indices.map { idx ->
        val fromIdx = sharpStarts[idx]
        val toIdx = sharpStarts[(idx + 1) % sharpStarts.size]
        val count = if (toIdx > fromIdx) toIdx - fromIdx else (n - fromIdx) + toIdx
        val chain = List(count) { step -> pieces[(fromIdx + step) % n] }
        if (chain.size == 1) chain.single() else buildArcLengthSmoothChain(chain, tolerance)
    }
    return loop.copy(pieces = mergedPieces)
}

/** Pairs holes across sections by minimum Euclidean distance so each hole forms a continuous track. */
private fun pairHolesAcrossSections(planars: List<OrientedSection.Planar>): List<List<OrientedLoop>> {
    val count = planars.first().holes.size
    val tracks = MutableList(count) { mutableListOf(planars.first().holes[it]) }
    for (s in 1 until planars.size) {
        val next = planars[s].holes
        val order = bestHoleMatching(tracks.map { it.last().center }, next.map { it.center })
        for (h in 0 until count) {
            tracks[h].add(next[order[h]])
        }
    }
    return tracks
}

private fun bestHoleMatching(prev: List<Vec3>, next: List<Vec3>): List<Int> {
    val exactLimit = 6
    if (prev.size <= exactLimit) {
        var bestPerm = next.indices.toList()
        var bestCost = Double.POSITIVE_INFINITY
        fun search(depth: Int, current: IntArray, used: BooleanArray, cost: Double) {
            if (cost >= bestCost) return
            if (depth == prev.size) {
                bestCost = cost
                bestPerm = current.toList()
                return
            }
            for (j in next.indices) {
                if (!used[j]) {
                    used[j] = true
                    current[depth] = j
                    val d = prev[depth].distanceTo(next[j])
                    search(depth + 1, current, used, cost + d * d)
                    used[j] = false
                }
            }
        }
        search(0, IntArray(prev.size), BooleanArray(next.size), 0.0)
        return bestPerm
    }
    val used = BooleanArray(next.size)
    return prev.map { p ->
        var pick = -1
        var bestDistSq = Double.POSITIVE_INFINITY
        for (i in next.indices) {
            if (used[i]) continue
            val d = next[i] - p
            val distSq = d dot d
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                pick = i
            }
        }
        used[pick] = true
        pick
    }
}

private fun buildSkin(
    rings: List<OrientedRing>,
    spec: LoftSpec,
    loopIndex: Int,
    allowOneToOne: Boolean,
    allowSmoothClosed: Boolean = true,
): BuiltSkin? {
    if (rings.any { it is OrientedRing.Apex }) return buildApexSkin(rings, spec, loopIndex)
    val loops = rings.map { (it as OrientedRing.Loop).loop }
    val freeEnds = spec.startEnd is LoftEnd.Free && spec.finishEnd is LoftEnd.Free
    val analytic = if ((spec.ruled || freeEnds) && loops.all { it.raw is ProfileLoop.Round }) {
        tryCoaxialRounds(loops, spec, loopIndex)
    } else {
        null
    }
    return analytic ?: when {
        allowSmoothClosed && loops.all { it.isSmoothClosed } && !shouldPreferAnalyticMultiPiece(loops, spec.tolerance, allowOneToOne) ->
            buildSmoothClosedSkin(loops, spec, loopIndex)
        else -> buildSegmentedSkin(loops, spec, loopIndex, allowOneToOne)
    }
}

/** Keeps matching multi-piece G1 loops (like two slots) segmented only when 1-to-1 avoids speed-ratio creases. */
private fun shouldPreferAnalyticMultiPiece(loops: List<OrientedLoop>, tolerance: Tolerance, allowOneToOne: Boolean): Boolean {
    if (!allowOneToOne) return false
    val counts = loops.map { it.pieces.size }.distinct()
    if (counts.size != 1 || counts.first() < 2 || !loops.all { loop -> loop.pieces.any { it.isStraight } }) return false
    val aligned = alignEqualCountLoops(loops, tolerance)
    return g1JoinsAligned(aligned, tolerance)
}

/**
 * Checks that every G1-smooth join kept unmerged in [aligned] either keeps a fixed tangent direction across sections
 * or preserves the adjacent piece-length ratio, so lofting across it cannot introduce a speed-ratio crease.
 */
private fun g1JoinsAligned(aligned: List<List<LoopPiece>>, tolerance: Tolerance): Boolean {
    val g1Tol = g1AngularTol(tolerance)
    val n = aligned.first().size
    for (j in 0 until n) {
        val prev = (j + n - 1) % n
        val smoothAll = aligned.all { row ->
            val a = row[prev].endTangent()
            val b = row[j].startTangent()
            (a cross b).length <= g1Tol && (a dot b) > 0.0
        }
        if (!smoothAll) continue
        for (k in 0 until aligned.lastIndex) {
            val t0 = aligned[k][j].startTangent()
            val t1 = aligned[k + 1][j].startTangent()
            if ((t0 cross t1).length <= g1Tol && (t0 dot t1) > 0.0) continue
            val lp0 = aligned[k][prev].length
            val lc0 = aligned[k][j].length
            val lp1 = aligned[k + 1][prev].length
            val lc1 = aligned[k + 1][j].length
            val lhs = lp0 * lc1
            val rhs = lc0 * lp1
            if (abs(lhs - rhs) > g1Tol * max(lhs, rhs)) return false
        }
    }
    return true
}

private fun centreOf(loop: OrientedLoop): Vec3 = (loop.raw as ProfileLoop.Round).centre.let { loop.frame.toWorld(Vec3(it.x, it.y, 0.0)) }

private fun standCoaxially(loops: List<OrientedLoop>, tol: Tolerance): Boolean {
    val axis = loops.first().frame.z
    val climbing = loops.map(::centreOf).zipWithNext().all { (from, to) ->
        val step = to - from
        val height = step dot axis
        height > tol.linear && (step - axis * height).length <= tol.linear
    }
    return climbing && loops.all { (it.frame.z cross axis).length <= tol.angular }
}

/** Coaxial circles share a seam, so only their radial profile changes along the axis. */
private fun tryCoaxialRounds(loops: List<OrientedLoop>, spec: LoftSpec, loopIndex: Int): BuiltSkin? {
    if (!standCoaxially(loops, spec.tolerance)) return null
    val tol = spec.tolerance
    val rounds = loops.map { it.raw as ProfileLoop.Round }
    val centers = loops.map(::centreOf)
    val axis = loops.first().frame.z
    val along = rounds.first().counterclockwise
    val refX = loops.first().frame.x
    val refY = loops.first().frame.y
    fun ring(k: Int): Edge {
        val circle = Circle(Frame(centers[k], refX, refY), rounds[k].radius)
        val v = Vertex(circle.point(0.0))
        return Edge(circle, 0.0, TWO_PI, v, v)
    }
    if (!spec.ruled && loops.size > 2) {
        val frame = Frame(centers.first(), refX, refY)
        val surface = roundWall(frame, centers, rounds, tol) ?: return null
        val start = Loop(listOf(Coedge(ring(0), along)))
        val end = Loop(listOf(Coedge(ring(loops.lastIndex), along)))
        val name = FaceName("${spec.name}.${LoftRoles.side(loopIndex, 0)}")
        return BuiltSkin(start, end, listOf(Face(surface, along, listOf(start, end.reversed()), name)))
    }
    val ringEdges = loops.indices.map(::ring)
    val sides = (0 until loops.lastIndex).map { k ->
        val h = (centers[k + 1] - centers[k]) dot axis
        val r0 = rounds[k].radius
        val r1 = rounds[k + 1].radius
        val wallFrame = Frame(centers[k], refX, refY)
        val surface = if (abs(r1 - r0) <= tol.linear) Cylinder(wallFrame, r0) else Cone(wallFrame, r0, (r1 - r0) / h)
        val sideLoops = listOf(Loop(listOf(Coedge(ringEdges[k], along))), Loop(listOf(Coedge(ringEdges[k + 1], !along))))
        Face(surface, forward = along, sideLoops, FaceName("${spec.name}.${LoftRoles.side(loopIndex, 0, k)}"))
    }
    return BuiltSkin(Loop(listOf(Coedge(ringEdges.first(), along))), Loop(listOf(Coedge(ringEdges.last(), along))), sides)
}

// A double knot shares the tangent between spans, leaving just the two cubic handles per interval.
private fun roundWall(frame: Frame, centers: List<Vec3>, rounds: List<ProfileLoop.Round>, tolerance: Tolerance): BSplineSurface? {
    if (centers.any { frame.offAxis(it) > tolerance.linear }) return null
    val radii = DoubleArray(rounds.size) { rounds[it].radius }
    val steps = 0 until radii.lastIndex
    if (steps.any { radii[it] < radii[it + 1] } && steps.any { radii[it] > radii[it + 1] }) return null
    val heights = centers.map { (it - frame.origin) dot frame.z }
    val cubic = 3
    val circle = normalizeKnotsToUnit(conicArc(Vec3.ZERO, frame.x, frame.y, 0.0, TWO_PI))
    val slope = fritschCarlsonSlopes(heights, radii, null, null)
    val profile = buildList {
        add(Vec2(radii.first(), heights.first()))
        for (i in 0 until heights.lastIndex) {
            val third = (heights[i + 1] - heights[i]) / cubic
            add(Vec2(radii[i] + slope[i] * third, heights[i] + third))
            add(Vec2(radii[i + 1] - slope[i + 1] * third, heights[i + 1] - third))
        }
        add(Vec2(radii.last(), heights.last()))
    }
    val params = heights.map { it / heights.last() }
    val knots = (listOf(params.first()) + params + params.last()).flatMap { listOf(it, it) }
    val net = circle.points.map { radial ->
        profile.map { frame.origin + frame.z * it.y + radial * it.x }
    }
    val weights = circle.weights?.map { weight -> List(profile.size) { weight } }
    return BSplineSurface(circle.degree, cubic, circle.knots, knots, net, weights)
}

/** Single closed periodic BSplineSurface skin when every section is G1-smooth closed (circles, ellipses, slots). */
private fun buildSmoothClosedSkin(loops: List<OrientedLoop>, spec: LoftSpec, loopIndex: Int): BuiltSkin {
    val aligned = alignSmoothClosedLoops(loops, spec.tolerance)
    val splines = aligned.map { it.second }
    val linearMulti = spec.ruled && loops.size > 2
    if (linearMulti) {
        val strips = buildRuledClosedStrips(aligned, spec, loopIndex)
        return BuiltSkin(Loop(listOf(aligned.first().first)), Loop(listOf(aligned.last().first)), strips)
    }
    val frames = loops.map { it.frame }
    val compat = makeCurvesCompatible(splines)
    val schedule = buildLoopVSchedule(listOf(compat), frames, spec)
    val surface = skinCompatibleCurves(compat, frames, schedule, spec)
    val rawStart = aligned.first().first
    val rawEnd = aligned.last().first
    val startEdge = syncedCapCoedge(rawStart, surface, atStart = true, rawStart.startVertex to rawStart.endVertex, spec.tolerance)
    val endEdge = syncedCapCoedge(rawEnd, surface, atStart = false, rawEnd.startVertex to rawEnd.endVertex, spec.tolerance)
    val sideLoops = listOf(Loop(listOf(startEdge)), Loop(listOf(endEdge.reversed())))
    val side = Face(surface, forward = true, sideLoops, FaceName("${spec.name}.${LoftRoles.side(loopIndex, 0)}"))
    return BuiltSkin(Loop(listOf(startEdge)), Loop(listOf(endEdge)), listOf(side))
}

private fun buildRuledClosedStrips(aligned: List<Pair<Coedge, BSplineCurve>>, spec: LoftSpec, loopIndex: Int): List<Face> {
    val ruledSpec = spec.copy(ruled = true, startEnd = LoftEnd.Free, finishEnd = LoftEnd.Free)
    return (0 until aligned.lastIndex).map { k ->
        val compat = makeCurvesCompatible(listOf(aligned[k].second, aligned[k + 1].second))
        val schedule = buildLoopVSchedule(listOf(compat), emptyList(), ruledSpec)
        val surface = skinCompatibleCurves(compat, emptyList(), schedule, ruledSpec)
        Face(
            surface,
            forward = true,
            listOf(Loop(listOf(aligned[k].first)), Loop(listOf(aligned[k + 1].first.reversed()))),
            FaceName("${spec.name}.${LoftRoles.side(loopIndex, 0, k)}"),
        )
    }
}

private fun alignSmoothClosedLoops(loops: List<OrientedLoop>, tolerance: Tolerance): List<Pair<Coedge, BSplineCurve>> {
    val result = mutableListOf<Pair<Coedge, BSplineCurve>>()
    val first = rotateSmoothClosed(loops.first(), 0.0)
    result.add(first)
    var prevSpline = first.second
    var prevCenter = loops.first().center
    for (k in 1 until loops.size) {
        val loop = loops[k]
        val shift = optimalSmoothShift(prevSpline, prevCenter, loop, tolerance)
        val rotated = rotateSmoothClosed(loop, shift)
        result.add(rotated)
        prevSpline = rotated.second
        prevCenter = loop.center
    }
    return result
}

private fun rotateSmoothClosed(loop: OrientedLoop, fractionShift: Double): Pair<Coedge, BSplineCurve> {
    val piece = loop.smoothClosedPiece ?: loop.pieces.single()
    val shift = wrapUnit(fractionShift)
    val zeroEps = 1e-12
    val curve = piece.curve
    return when (curve) {
        is Circle -> {
            val angle = shift * TWO_PI
            val c = cos(angle)
            val s = sin(angle)
            val f = curve.frame
            val rotFrame = Frame(f.origin, f.x * c + f.y * s, f.y * c - f.x * s)
            val rotCircle = Circle(rotFrame, curve.radius)
            val v = Vertex(rotCircle.point(0.0))
            val coedge = Coedge(Edge(rotCircle, 0.0, TWO_PI, v, v), true)
            val sp = normalizeKnotsToUnit(conicArc(rotFrame.origin, rotFrame.x * curve.radius, rotFrame.y * curve.radius, 0.0, TWO_PI))
            coedge to sp
        }
        else -> {
            val snapRel = 1e-5
            val sp = if (shift <= zeroEps || shift >= 1.0 - zeroEps) {
                piece.spline
            } else {
                val tRaw = piece.parameterAt(shift * piece.length)
                val t = snapToExistingKnot(piece.spline, tRaw, snapRel)
                if (t <= piece.spline.from || t >= piece.spline.to) {
                    piece.spline
                } else {
                    normalizeKnotsToUnit(piece.spline.startingAt(t))
                }
            }
            val v = Vertex(sp.point(sp.from))
            val coedge = Coedge(Edge(sp, sp.from, sp.to, v, v), true)
            coedge to sp
        }
    }
}

private fun optimalSmoothShift(prevSpline: BSplineCurve, prevCenter: Vec3, next: OrientedLoop, tolerance: Tolerance): Double {
    val prevMap = ArcLengthMap(prevSpline)
    val prevLen = prevMap.totalLength
    val nextPiece = next.smoothClosedPiece ?: next.pieces.single()
    return LoopTurn(
        prevAt = { s -> prevSpline.point(prevMap.parameterAt(prevLen * s)) - prevCenter },
        prevBreaks = emptyList(),
        nextAt = { s -> nextPiece.pointAtFraction(s) - next.center },
        nextTangent = nextPiece::unitTangentAtFraction,
        nextBreaks = listOf(0.0),
        tolerance,
    ).best()
}

/**
 * How far round one closed section starts for its points to lie closest to those of the section before it, both going
 * round at an even pace: where the sum over the round of the products of the points across from each other, each from
 * its section's middle, is largest. Points are at fractions of the way round.
 */
private class LoopTurn(
    private val prevAt: (Double) -> Vec3,
    private val prevBreaks: List<Double>,
    private val nextAt: (Double) -> Vec3,
    private val nextTangent: (Double) -> Vec3,
    private val nextBreaks: List<Double>,
    private val tolerance: Tolerance,
) {
    /** At how many points round a section its best start is looked for, and into how many spans at least a round is summed. */
    private val samples = 64
    private val spans = samples / 4

    /**
     * The best start. The samples only find the peak: their sum is level between one sample passing a corner and the
     * next, and rounding would pick the place there. The place is where the whole round's sum stops growing.
     */
    fun best(): Double {
        val step = 1.0 / samples
        var low = sampled() * step
        var high = low
        var (rise, fall) = growth(low).let { it to it }
        if (rise == 0.0) return wrapUnit(low)
        repeat(samples) {
            if (rise > 0.0 && fall <= 0.0) return wrapUnit(level(low, high, rise, fall))
            if (rise > 0.0) {
                low = high
                rise = fall
                high += step
                fall = growth(high)
            } else {
                high = low
                fall = rise
                low -= step
                rise = growth(low)
            }
        }
        return wrapUnit(low)
    }

    /** The first of the samples the sum is largest at: those as large as within what the tolerance moves it are the same. */
    private fun sampled(): Int {
        val one = Array(samples) { prevAt(it.toDouble() / samples) }
        val other = Array(samples) { nextAt(it.toDouble() / samples) }
        var lengthSum = 0.0
        for (i in 0 until samples) lengthSum += one[i].length + other[i].length
        var bestScore = Double.NEGATIVE_INFINITY
        val scores = DoubleArray(samples) { shift ->
            var sum = 0.0
            for (i in 0 until samples) sum += one[i] dot other[(i + shift) % samples]
            if (sum > bestScore) bestScore = sum
            sum
        }
        val threshold = bestScore - lengthSum * tolerance.linear
        return scores.indexOfFirst { it >= threshold }
    }

    /** How fast the sum over the whole round grows as the next section starts [shift] further on, summed between all corners. */
    private fun growth(shift: Double): Double {
        val breaks = DoubleArray(prevBreaks.size + nextBreaks.size + spans + 1)
        var idx = 0
        for (b in prevBreaks) breaks[idx++] = b
        for (b in nextBreaks) breaks[idx++] = wrapUnit(b - shift)
        for (i in 0 until spans) breaks[idx++] = i.toDouble() / spans
        breaks[idx] = 1.0
        breaks.sort()
        var total = 0.0
        for (i in 0 until breaks.lastIndex) {
            val from = breaks[i]
            val to = breaks[i + 1]
            if (to <= from) continue
            val middle = (from + to) / 2
            val reach = (to - from) / 2
            for (g in GAUSS_5_NODES.indices) {
                val at = middle + reach * GAUSS_5_NODES[g]
                total += GAUSS_5_WEIGHTS[g] * reach * (prevAt(at) dot nextTangent(wrapUnit(at + shift)))
            }
        }
        return total
    }

    /** Where the growth is none between [from], where it is [rise], and [to], where it is [fall], by the chord between them. */
    private fun level(from: Double, to: Double, rise: Double, fall: Double): Double {
        var (low, high) = from to to
        var (above, below) = rise to fall
        var last = 0
        while (true) {
            val at = (low * below - high * above) / (below - above)
            if (at <= low || at >= high) return at.coerceIn(low, high)
            val here = growth(at)
            if (here > 0.0) {
                low = at
                above = here
                if (last > 0) below /= 2
                last = 1
            } else {
                high = at
                below = here
                if (last < 0) above /= 2
                last = -1
            }
            if (here == 0.0) return at
        }
    }
}

/**
 * The first of [scores] as large as the largest, each a sum of products of [points]: those apart by less than moving
 * every point by the tolerance makes are the same, so that rounding does not choose between two starts as good.
 */
private fun firstBest(scores: List<Double>, points: List<Vec3>, tolerance: Tolerance): Int {
    val best = scores.max() - points.sumOf { it.length } * tolerance.linear
    return scores.indexOfFirst { it >= best }
}

/** Segmented lofting for general loops (polygons, slots, stars, L-shapes, real body cross-sections). */
private fun buildSegmentedSkin(loops: List<OrientedLoop>, spec: LoftSpec, loopIndex: Int, allowOneToOne: Boolean): BuiltSkin? {
    val tol = spec.tolerance
    val aligned = alignAndSubdivideLoops(loops, tol, allowOneToOne) ?: return null
    val pieceCount = aligned.first().size
    val sectionCount = aligned.size
    val vertices = List(sectionCount) { k -> List(pieceCount) { j -> Vertex(aligned[k][j].startPoint) } }
    val snapped = List(sectionCount) { k ->
        List(pieceCount) { j ->
            snapPieceToVertices(aligned[k][j], vertices[k][j].position, vertices[k][(j + 1) % pieceCount].position, tol)
        }
    }
    val sectionEdges = List(sectionCount) { k ->
        List(pieceCount) { j -> snapped[k][j].makeEdge(vertices[k][j], vertices[k][(j + 1) % pieceCount]) }
    }
    val grid = SegmentedGrid(snapped, loops.map { it.frame }, vertices, sectionEdges)
    val linearMulti = spec.ruled && sectionCount > 2
    return if (linearMulti) {
        BuiltSkin(Loop(sectionEdges.first()), Loop(sectionEdges.last()), buildRuledSegmentedSides(grid, spec, loopIndex))
    } else {
        buildSmoothSegmentedSides(grid, spec, loopIndex)
    }
}

/** Ensures every piece's curve & spline start/end match its shared vertices exactly without losing curve fidelity. */
private fun snapPieceToVertices(piece: LoopPiece, startPos: Vec3, endPos: Vec3, tolerance: Tolerance): LoopPiece {
    val gapStart = piece.startPoint.distanceTo(startPos)
    val gapEnd = piece.endPoint.distanceTo(endPos)
    val tiny = 1e-12
    if (gapStart <= tiny && gapEnd <= tiny) return piece
    return when {
        piece.isStraight -> {
            val len = startPos.distanceTo(endPos)
            if (len <= tolerance.linear) return piece
            val line = Line(startPos, (endPos - startPos) / len)
            val sp = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(startPos, endPos))
            LoopPiece(line, 0.0, len, true, sp, len, isStraight = true)
        }
        piece.curve is BSplineCurve -> {
            val pts = listOf(startPos) + piece.spline.points.drop(1).dropLast(1) + endPos
            val sp = piece.spline.copy(points = pts)
            piece.copy(curve = sp, start = sp.from, end = sp.to, forward = true, spline = sp)
        }
        else -> piece
    }
}

private fun buildRuledSegmentedSides(grid: SegmentedGrid, spec: LoftSpec, loopIndex: Int): List<Face> {
    val pieceCount = grid.aligned.first().size
    val tol = spec.tolerance
    val ruledSpec = spec.copy(ruled = true, startEnd = LoftEnd.Free, finishEnd = LoftEnd.Free)
    val sides = mutableListOf<Face>()
    for (k in 0 until grid.aligned.lastIndex) {
        val rails = List(pieceCount) { j -> straightRailEdge(grid.vertices[k][j], grid.vertices[k + 1][j], tol) }
        val compatPairs = List(pieceCount) { j -> makeCurvesCompatible(listOf(grid.aligned[k][j].spline, grid.aligned[k + 1][j].spline)) }
        val schedule = buildLoopVSchedule(compatPairs, emptyList(), ruledSpec)
        for (j in 0 until pieceCount) {
            val next = (j + 1) % pieceCount
            val surface = tryPlanarQuad(grid.aligned[k][j], grid.aligned[k + 1][j], tol)
                ?: skinCompatibleCurves(compatPairs[j], emptyList(), schedule, ruledSpec)
            val faceLoop = Loop(
                listOf(
                    grid.sectionEdges[k][j],
                    Coedge(rails[next], true),
                    grid.sectionEdges[k + 1][j].reversed(),
                    Coedge(rails[j], false),
                ),
            )
            sides.add(Face(surface, forward = true, listOf(faceLoop), FaceName("${spec.name}.${LoftRoles.side(loopIndex, j, k)}")))
        }
    }
    return sides
}

private fun buildSmoothSegmentedSides(grid: SegmentedGrid, spec: LoftSpec, loopIndex: Int): BuiltSkin {
    val pieceCount = grid.aligned.first().size
    val tol = spec.tolerance
    val freeLinearTwo = grid.aligned.size == 2 && spec.startEnd is LoftEnd.Free && spec.finishEnd is LoftEnd.Free
    val rawCompat = List(pieceCount) { j -> makeCurvesCompatible(grid.aligned.map { it[j].spline }) }
    val allCompat = if (freeLinearTwo) rawCompat else unifyLoopWeightsForCurvedV(rawCompat, tol)
    // One loop-wide v-schedule guarantees adjacent faces share bit-for-bit identical lateral rail curves.
    val schedule = buildLoopVSchedule(allCompat, grid.frames, spec)
    val surfaces = List(pieceCount) { j ->
        val planar = if (freeLinearTwo) tryPlanarQuad(grid.aligned[0][j], grid.aligned[1][j], tol) else null
        planar ?: skinCompatibleCurves(allCompat[j], grid.frames, schedule, spec)
    }
    val startEdges = List(pieceCount) { j ->
        val next = (j + 1) % pieceCount
        syncedCapCoedge(
            grid.sectionEdges.first()[j],
            surfaces[j],
            atStart = true,
            grid.vertices.first()[j] to grid.vertices.first()[next],
            tol,
        )
    }
    val endEdges = List(pieceCount) { j ->
        val next = (j + 1) % pieceCount
        syncedCapCoedge(
            grid.sectionEdges.last()[j],
            surfaces[j],
            atStart = false,
            grid.vertices.last()[j] to grid.vertices.last()[next],
            tol,
        )
    }
    val rails = List(pieceCount) { j ->
        railEdgeFromSurface(surfaces[j], grid.vertices.first()[j], grid.vertices.last()[j], tol)
    }
    val sides = List(pieceCount) { j ->
        val next = (j + 1) % pieceCount
        val faceLoop = Loop(
            listOf(
                startEdges[j],
                Coedge(rails[next], true),
                endEdges[j].reversed(),
                Coedge(rails[j], false),
            ),
        )
        Face(surfaces[j], forward = true, listOf(faceLoop), FaceName("${spec.name}.${LoftRoles.side(loopIndex, j)}"))
    }
    return BuiltSkin(Loop(startEdges), Loop(endEdges), sides)
}

/**
 * Keeps [coedge] when it lies on [surface] within [tolerance], or replaces it with [surface]'s exact boundary iso-curve
 * when rational-to-cubic approximation shifted the skinned boundary slightly off the original rational edge.
 */
private fun syncedCapCoedge(
    coedge: Coedge,
    surface: Surface,
    atStart: Boolean,
    verts: Pair<Vertex, Vertex>,
    tolerance: Tolerance,
): Coedge {
    if (surface !is BSplineSurface) return coedge
    val e = coedge.edge
    val half = 0.5
    val checkLimit = tolerance.linear * half
    val sampleDivs = 8
    val off = e.curve is BSplineCurve || (1 until sampleDivs).any { step ->
        val pt = e.curve.point(e.start + (e.end - e.start) * step / sampleDivs)
        surface.point(surface.parameters(pt)).distanceTo(pt) > checkLimit
    }
    if (!off) return coedge
    val pts = surface.net.map { row -> if (atStart) row.first() else row.last() }
    val w = surface.weights?.map { row -> if (atStart) row.first() else row.last() }
    val iso = BSplineCurve(surface.degreeU, surface.knotsU, pts, w)
    val endsMatch = iso.point(iso.from).distanceTo(verts.first.position) <= checkLimit &&
        iso.point(iso.to).distanceTo(verts.second.position) <= checkLimit
    return if (endsMatch) Coedge(Edge(iso, iso.from, iso.to, verts.first, verts.second), true) else coedge
}

private fun straightRailEdge(v0: Vertex, v1: Vertex, tolerance: Tolerance): Edge {
    val len = v0.position.distanceTo(v1.position)
    if (len <= tolerance.linear) {
        fail(FailureKind.INVALID_INPUT, "two loft sections meet at the same point", at = listOf(v0.position))
    }
    return Edge(Line(v0.position, (v1.position - v0.position) / len), 0.0, len, v0, v1)
}

private fun railEdgeFromSurface(surface: Surface, v0: Vertex, v1: Vertex, tolerance: Tolerance): Edge {
    if (surface !is BSplineSurface || surface.degreeV == 1) return straightRailEdge(v0, v1, tolerance)
    val col = surface.net.first()
    val wCol = surface.weights?.first()
    val p0 = v0.position
    val p1 = v1.position
    val len = p0.distanceTo(p1)
    if (len <= tolerance.linear) {
        fail(FailureKind.INVALID_INPUT, "two loft sections meet at the same point", at = listOf(p0))
    }
    val weightEps = 1e-9
    val dir = (p1 - p0) / len
    val isLine = col.all { pt -> ((pt - p0) cross dir).length <= tolerance.linear } &&
        (wCol == null || wCol.all { abs(it - wCol.first()) <= weightEps })
    if (isLine) return Edge(Line(p0, dir), 0.0, len, v0, v1)
    val curve = BSplineCurve(surface.degreeV, surface.knotsV, col, wCol)
    return Edge(curve, curve.from, curve.to, v0, v1)
}

private fun tryPlanarQuad(bottom: LoopPiece, top: LoopPiece, tolerance: Tolerance): Plane? {
    if (!bottom.isStraight || !top.isStraight) return null
    val p00 = bottom.startPoint
    val p10 = bottom.endPoint
    val p01 = top.startPoint
    val p11 = top.endPoint
    val n1 = (p10 - p00) cross (p11 - p00)
    val n2 = (p11 - p00) cross (p01 - p00)
    val normalSum = n1 + n2
    val areaFloor = tolerance.linear * tolerance.linear
    if (normalSum.length <= areaFloor) return null
    val unitN = normalSum.normalized()
    val validOrientation = (n1.length <= areaFloor || (n1 dot unitN) > 0.0) &&
        (n2.length <= areaFloor || (n2 dot unitN) > 0.0)
    val flat = listOf(p10, p11, p01).all { abs((it - p00) dot unitN) <= tolerance.linear }
    return if (validOrientation && flat) Plane(Frame.fromZ(p00, unitN, (p10 - p00).normalized())) else null
}

/**
 * Aligns loop start positions to minimize twist and splits loops to a common piece count without creating slivers.
 */
private fun alignAndSubdivideLoops(loops: List<OrientedLoop>, tolerance: Tolerance, allowOneToOne: Boolean): List<List<LoopPiece>>? {
    val maxOneToOneDiff = 0.25
    val counts = loops.map { it.pieces.size }.distinct()
    if (allowOneToOne && counts.size == 1 && counts.first() >= 2) {
        val oneToOne = alignEqualCountLoops(loops, tolerance)
        if (isWellMatchedOneToOne(oneToOne, maxOneToOneDiff, tolerance)) return oneToOne
    }
    val g1Merged = loops.map { mergeG1Chains(it, tolerance) }
    val mergedCounts = g1Merged.map { it.pieces.size }.distinct()
    if (allowOneToOne && mergedCounts.size == 1 && mergedCounts.first() >= 2) {
        val oneToOne = alignEqualCountLoops(g1Merged, tolerance)
        if (isWellMatchedOneToOne(oneToOne, maxOneToOneDiff, tolerance)) return oneToOne
    }
    return alignByArcLengthClusters(g1Merged, tolerance)
}

private fun isWellMatchedOneToOne(aligned: List<List<LoopPiece>>, maxDiff: Double, tolerance: Tolerance): Boolean =
    maxMatchedFractionDiff(aligned) <= maxDiff &&
        maxAdjacentSplitShift(aligned) <= 1.0 - maxDiff &&
        g1JoinsAligned(aligned, tolerance)

private fun maxAdjacentSplitShift(aligned: List<List<LoopPiece>>): Double {
    val n = aligned.first().size
    var worst = 0.0
    for (k in 1 until aligned.size) {
        for (j in 0 until n) {
            val prev = (j + n - 1) % n
            val lp0 = aligned[k - 1][prev].length
            val lc0 = aligned[k - 1][j].length
            val lp1 = aligned[k][prev].length
            val lc1 = aligned[k][j].length
            val s0 = lp0 + lc0
            val s1 = lp1 + lc1
            if (s0 > 0.0 && s1 > 0.0) {
                worst = max(worst, abs(lp0 / s0 - lp1 / s1))
            }
        }
    }
    return worst
}

private fun alignEqualCountLoops(loops: List<OrientedLoop>, tolerance: Tolerance): List<List<LoopPiece>> {
    val aligned = mutableListOf(loops.first().pieces)
    for ((before, loop) in loops.zipWithNext()) {
        val one = aligned.last().startsAndMiddles(before.center)
        val other = loop.pieces.startsAndMiddles(loop.center)
        val scores = loop.pieces.indices.map { shift -> one.indices.sumOf { one[it] dot other[(it + 2 * shift) % other.size] } }
        val start = firstBest(scores, one + other, tolerance)
        aligned.add(loop.pieces.drop(start) + loop.pieces.take(start))
    }
    return aligned
}

/** The start and the middle of each of these pieces, in turn, from [center]. */
private fun List<LoopPiece>.startsAndMiddles(center: Vec3): List<Vec3> =
    flatMap { listOf(it.startPoint - center, it.pointAtFraction(1.0 / 2) - center) }

private fun maxMatchedFractionDiff(aligned: List<List<LoopPiece>>): Double {
    val fracLists = aligned.map { pieces ->
        val total = pieces.sumOf { it.length }
        var acc = 0.0
        pieces.map { piece ->
            val f = acc / total
            acc += piece.length
            f
        }
    }
    var worst = 0.0
    for (k in 1 until fracLists.size) {
        for (j in fracLists[k].indices) {
            val d = abs(fracLists[k][j] - fracLists[k - 1][j])
            worst = max(worst, min(d, 1.0 - d))
        }
    }
    return worst
}

private fun alignByArcLengthClusters(loops: List<OrientedLoop>, tolerance: Tolerance): List<List<LoopPiece>>? {
    val shifted = mutableListOf(ShiftedLoop(loops.first(), 0.0))
    for (k in 1 until loops.size) {
        val shift = optimalGeneralShift(shifted.last(), loops[k], tolerance)
        shifted.add(ShiftedLoop(loops[k], shift))
    }
    val clusters = buildBreakClusters(shifted, tolerance)
    if (clusters.isEmpty()) return null
    return shifted.map { sl ->
        val breaks = clusters.map { cluster -> cluster.fractionFor(sl) }.sorted()
        extractPiecesAtFractions(sl, breaks, tolerance) ?: return null
    }
}

private class ShiftedLoop(val loop: OrientedLoop, val shift: Double) {
    val cumulativeFractions: DoubleArray = DoubleArray(loop.pieces.size + 1).also { arr ->
        var acc = 0.0
        for (i in loop.pieces.indices) {
            arr[i] = acc / loop.totalLength
            acc += loop.pieces[i].length
        }
        arr[loop.pieces.size] = 1.0
    }

    val vertexFractions: List<Double> = if (loop.pieces.size == 1 && loop.isSmoothClosed) {
        emptyList()
    } else {
        loop.pieces.indices.map { i -> wrapUnit(cumulativeFractions[i] - shift) }
    }

    fun pointAt(s: Double): Vec3 = pieceAt(s).let { (piece, local) -> piece.pointAtFraction(local) }

    fun tangentAt(s: Double): Vec3 = pieceAt(s).let { (piece, local) -> piece.unitTangentAtFraction(local) }

    /** The piece [s] of the way round, and how far along it. */
    private fun pieceAt(s: Double): Pair<LoopPiece, Double> {
        val rawS = wrapUnit(s + shift)
        val idx = pieceIndexAt(rawS)
        val f0 = cumulativeFractions[idx]
        val f1 = cumulativeFractions[idx + 1]
        return loop.pieces[idx] to if (f1 > f0) (rawS - f0) / (f1 - f0) else 0.0
    }

    fun pieceIndexAt(rawS: Double): Int {
        var lo = 0
        var hi = loop.pieces.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (rawS < cumulativeFractions[mid + 1]) hi = mid else lo = mid + 1
        }
        return lo
    }
}

private fun wrapUnit(x: Double): Double = ((x % 1.0) + 1.0) % 1.0

private fun optimalGeneralShift(prev: ShiftedLoop, next: OrientedLoop, tolerance: Tolerance): Double {
    val nextRaw = ShiftedLoop(next, 0.0)
    val wrapped = LoopTurn(
        prevAt = { s -> prev.pointAt(s) - prev.loop.center },
        prevBreaks = prev.vertexFractions,
        nextAt = { s -> nextRaw.pointAt(s) - next.center },
        nextTangent = nextRaw::tangentAt,
        nextBreaks = nextRaw.vertexFractions,
        tolerance,
    ).best()
    if (next.pieces.size > 1) {
        val snap = 0.005
        val nearestCorner = nextRaw.cumulativeFractions.dropLast(1).minByOrNull { circularDist(it, wrapped) }
        if (nearestCorner != null && circularDist(nearestCorner, wrapped) <= snap) return nearestCorner
    }
    return wrapped
}

private fun circularDist(a: Double, b: Double): Double {
    val d = abs(wrapUnit(a) - wrapUnit(b))
    return min(d, 1.0 - d)
}

private class BreakCluster(val entries: MutableList<Pair<ShiftedLoop, Double>>) {
    val mean: Double get() = entries.sumOf { it.second } / entries.size

    fun hasLoop(loop: ShiftedLoop): Boolean = entries.any { it.first === loop }

    fun fractionFor(loop: ShiftedLoop): Double = entries.firstOrNull { it.first === loop }?.second ?: mean
}

private fun buildBreakClusters(shifted: List<ShiftedLoop>, tolerance: Tolerance): List<BreakCluster> {
    val minFrac = 1e-3
    val tolFactor = 10.0
    val half = 0.5
    val minGap = max(minFrac, shifted.maxOf { tolerance.linear * tolFactor / it.loop.totalLength })
    val all = shifted.flatMap { sl -> sl.vertexFractions.map { sl to it } }.sortedBy { it.second }
    if (all.isEmpty()) return listOf(BreakCluster(mutableListOf(shifted.first() to 0.0)))
    val clusters = mutableListOf<BreakCluster>()
    for ((sl, frac) in all) {
        val near = clusters.lastOrNull()?.takeIf { abs(frac - it.mean) <= minGap && !it.hasLoop(sl) }
        if (near != null) {
            near.entries.add(sl to frac)
        } else {
            clusters.add(BreakCluster(mutableListOf(sl to frac)))
        }
    }
    if (clusters.size >= 2) {
        val first = clusters.first()
        val last = clusters.last()
        val wrapGap = (1.0 - last.mean) + first.mean
        if (wrapGap <= minGap && last.entries.none { first.hasLoop(it.first) }) {
            for ((sl, f) in last.entries) {
                first.entries.add(sl to if (f > half) 0.0 else f)
            }
            clusters.removeAt(clusters.lastIndex)
        }
    }
    return clusters
}

private fun extractPiecesAtFractions(sl: ShiftedLoop, fractions: List<Double>, tolerance: Tolerance): List<LoopPiece>? {
    if (fractions.isEmpty()) return null
    val rawBreaks = fractions.map { wrapUnit(it + sl.shift) }
    if (sl.loop.pieces.size == 1) {
        return splitClosedSinglePieceAtBreaks(sl.loop.pieces.single(), rawBreaks)
    }
    return rawBreaks.indices.map { i ->
        val a = rawBreaks[i]
        val b = rawBreaks[(i + 1) % rawBreaks.size]
        subPieceBetween(sl, a, b, tolerance) ?: return null
    }
}

/**
 * Splits a single closed piece (Circle or closed BSplineCurve) sequentially in one pass so consecutive pieces share
 * exact endpoints and exact Boehm rational weights at every split vertex.
 */
private fun splitClosedSinglePieceAtBreaks(piece: LoopPiece, rawBreaks: List<Double>): List<LoopPiece>? {
    val zeroEps = 1e-12
    val curve = piece.curve
    if (curve is Circle) return splitCircleAtBreaks(curve, rawBreaks, zeroEps)
    val startRaw = rawBreaks.first()
    val snapRel = 1e-6
    val rotated = rotateSplineToFraction(piece, startRaw, zeroEps, snapRel)
    val parts = if (rawBreaks.size == 1) {
        listOf(rotated)
    } else {
        val rotatedMap = ArcLengthMap(rotated)
        val totalLen = rotatedMap.totalLength
        val paramBreaks = rawBreaks.drop(1).map {
            snapToExistingKnot(rotated, rotatedMap.parameterAt(wrapUnit(it - startRaw) * totalLen), snapRel)
        }
        splitSplineSequentially(rotated, paramBreaks, zeroEps) ?: return null
    }
    return parts.map { raw ->
        val norm = normalizeKnotsToUnit(raw)
        LoopPiece(norm, norm.from, norm.to, true, norm, curveArcLength(norm), isStraight = false)
    }
}

private fun splitCircleAtBreaks(curve: Circle, rawBreaks: List<Double>, zeroEps: Double): List<LoopPiece> = rawBreaks.indices.map { i ->
    val a = rawBreaks[i]
    val span = wrapUnit(rawBreaks[(i + 1) % rawBreaks.size] - a).let { if (it <= zeroEps) 1.0 else it }
    val t0 = a * TWO_PI
    val t1 = (a + span) * TWO_PI
    val f = curve.frame
    val sp = normalizeKnotsToUnit(conicArc(f.origin, f.x * curve.radius, f.y * curve.radius, t0, t1))
    LoopPiece(curve, t0, t1, true, sp, span * TWO_PI * curve.radius, isStraight = false)
}

private fun rotateSplineToFraction(piece: LoopPiece, startRaw: Double, zeroEps: Double, snapRel: Double): BSplineCurve {
    if (startRaw <= zeroEps || startRaw >= 1.0 - zeroEps) return piece.spline
    val t0 = snapToExistingKnot(piece.spline, piece.parameterAt(startRaw * piece.length), snapRel)
    return if (t0 <= piece.spline.from || t0 >= piece.spline.to) {
        piece.spline
    } else {
        normalizeKnotsToUnit(piece.spline.startingAt(t0))
    }
}

private fun splitSplineSequentially(curve: BSplineCurve, paramBreaks: List<Double>, zeroEps: Double): List<BSplineCurve>? {
    var remainder = curve
    val parts = mutableListOf<BSplineCurve>()
    for (t in paramBreaks) {
        if (t <= remainder.from + zeroEps || t >= remainder.to - zeroEps) return null
        val (left, right) = remainder.splitAt(t)
        parts.add(left)
        remainder = right
    }
    parts.add(remainder)
    return parts
}

private fun subPieceBetween(sl: ShiftedLoop, fromRaw: Double, toRaw: Double, tolerance: Tolerance): LoopPiece? {
    val zeroEps = 1e-12
    val span = wrapUnit(toRaw - fromRaw).let { if (it <= zeroEps) 1.0 else it }
    val endRaw = fromRaw + span
    val idx = findContainingPiece(sl, fromRaw, endRaw)
    return if (idx >= 0) {
        val f0 = sl.cumulativeFractions[idx]
        val f1 = sl.cumulativeFractions[idx + 1]
        val shiftOff = when {
            fromRaw >= f0 - zeroEps && endRaw <= f1 + zeroEps -> 0.0
            fromRaw + 1.0 >= f0 - zeroEps && endRaw + 1.0 <= f1 + zeroEps -> 1.0
            else -> -1.0
        }
        val u0 = (((fromRaw + shiftOff) - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
        val u1 = (((endRaw + shiftOff) - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
        if (u1 - u0 <= zeroEps) null else slicePiece(sl.loop.pieces[idx], u0, u1)
    } else {
        stitchSpanAsPiece(sl, fromRaw, endRaw, tolerance)
    }
}

private fun findContainingPiece(sl: ShiftedLoop, fromRaw: Double, endRaw: Double): Int {
    val eps = 1e-11
    val n = sl.loop.pieces.size
    val cum = sl.cumulativeFractions
    val i0 = findContainingShift(cum, fromRaw, endRaw, eps)
    val iPlus = findContainingShift(cum, fromRaw + 1.0, endRaw + 1.0, eps)
    val iMinus = findContainingShift(cum, fromRaw - 1.0, endRaw - 1.0, eps)
    var best = n
    if (i0 in 0 until best) best = i0
    if (iPlus in 0 until best) best = iPlus
    if (iMinus in 0 until best) best = iMinus
    return if (best < n) best else -1
}

private fun findContainingShift(cum: DoubleArray, a: Double, b: Double, eps: Double): Int {
    if (a + eps < 0.0 || b - eps > 1.0) return -1
    val n = cum.size - 1
    var lo = 0
    var hi = n
    val needEnd = b - eps
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (cum[mid + 1] >= needEnd) hi = mid else lo = mid + 1
    }
    var i = lo
    while (i < n && cum[i] <= a + eps) {
        if (cum[i + 1] >= needEnd) return i
        i++
    }
    return -1
}

private fun slicePiece(piece: LoopPiece, u0: Double, u1: Double): LoopPiece {
    val zeroEps = 1e-12
    if (u0 <= zeroEps && u1 >= 1.0 - zeroEps) return piece
    val curve = piece.curve
    val subLen = piece.length * (u1 - u0)
    return when (curve) {
        is Line -> {
            val t0 = piece.start + (piece.end - piece.start) * u0
            val t1 = piece.start + (piece.end - piece.start) * u1
            val p0 = curve.point(t0)
            val p1 = curve.point(t1)
            val sp = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(p0, p1))
            LoopPiece(curve, t0, t1, true, sp, p0.distanceTo(p1), isStraight = true)
        }
        is Circle -> {
            val span = piece.end - piece.start
            val (t0, t1) = if (piece.forward) {
                (piece.start + span * u0) to (piece.start + span * u1)
            } else {
                (piece.end - span * u1) to (piece.end - span * u0)
            }
            val f = curve.frame
            val rawSp = conicArc(f.origin, f.x * curve.radius, f.y * curve.radius, t0, t1).let {
                if (piece.forward) it else it.reversed()
            }
            LoopPiece(curve, t0, t1, piece.forward, normalizeKnotsToUnit(rawSp), subLen, isStraight = false)
        }
        else -> {
            val snapRel = 1e-6
            val sp = piece.spline
            val tStart = if (u0 <= zeroEps) sp.from else snapToExistingKnot(sp, piece.parameterAt(u0 * piece.length), snapRel)
            val tEnd = if (u1 >= 1.0 - zeroEps) sp.to else snapToExistingKnot(sp, piece.parameterAt(u1 * piece.length), snapRel)
            val atStart = tStart <= sp.from + zeroEps
            val atEnd = tEnd >= sp.to - zeroEps
            val cut = when {
                atStart && atEnd -> sp
                atStart -> sp.splitAt(tEnd).first
                atEnd -> sp.splitAt(tStart).second
                else -> sp.splitAt(tStart).second.splitAt(tEnd).first
            }
            val clean = normalizeKnotsToUnit(cut)
            LoopPiece(clean, clean.from, clean.to, true, clean, subLen, isStraight = false)
        }
    }
}

private fun stitchSpanAsPiece(sl: ShiftedLoop, fromRaw: Double, endRaw: Double, tolerance: Tolerance): LoopPiece? {
    val subPieces = mutableListOf<LoopPiece>()
    val eps = 1e-11
    var cur = fromRaw
    while (cur < endRaw - eps) {
        val wrappedCur = wrapUnit(cur)
        val idx = sl.pieceIndexAt(wrappedCur)
        val f0 = sl.cumulativeFractions[idx]
        val f1 = sl.cumulativeFractions[idx + 1]
        val pieceEnd = cur + (f1 - wrappedCur)
        val next = min(endRaw, pieceEnd)
        val u0 = ((wrappedCur - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
        val u1 = ((wrappedCur + (next - cur) - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
        if (u1 - u0 > eps) subPieces.add(slicePiece(sl.loop.pieces[idx], u0, u1))
        cur = next
    }
    return when {
        subPieces.isEmpty() -> null
        subPieces.size == 1 -> subPieces.single()
        else -> concatenateSplines(subPieces, tolerance)
    }
}

/** Concatenates sub-pieces with arc-length-proportional knot spans so speed stays consistent across joins. */
private fun concatenateSplines(subPieces: List<LoopPiece>, tolerance: Tolerance): LoopPiece {
    val totalLen = subPieces.sumOf { it.length }
    val targetDeg = subPieces.maxOf { it.spline.degree }
    val anyRational = subPieces.any { it.spline.weights != null }
    val elevated = subPieces.map { elevateCurveDegree(normalizeKnotsToUnit(it.spline), targetDeg) }
    val knots = mutableListOf<Double>()
    val pts = mutableListOf<Vec3>()
    val weights = if (anyRational) mutableListOf<Double>() else null
    repeat(targetDeg + 1) { knots.add(0.0) }
    pts.add(elevated.first().points.first())
    weights?.add(elevated.first().weights?.first() ?: 1.0)
    var acc = 0.0
    elevated.forEachIndexed { idx, sp ->
        val base = acc / totalLen
        val frac = subPieces[idx].length / totalLen
        acc += subPieces[idx].length
        val inner = sp.knots.drop(targetDeg + 1).dropLast(targetDeg + 1).map { base + it * frac }
        knots.addAll(inner)
        if (idx < elevated.lastIndex) {
            val joinKnot = acc / totalLen
            repeat(targetDeg) { knots.add(joinKnot) }
        }
        pts.addAll(sp.points.drop(1))
        if (weights != null) {
            val prevW = weights.last()
            val w = sp.weights ?: List(sp.points.size) { 1.0 }
            val scale = prevW / w.first()
            weights.addAll(w.drop(1).map { it * scale })
        }
    }
    repeat(targetDeg + 1) { knots.add(1.0) }
    val joined = BSplineCurve(targetDeg, knots, pts, weights)
    val weightEps = 1e-9
    val jw = joined.weights
    val clean = if (jw != null && abs(jw.first() - jw.last()) > weightEps) {
        normalizeKnotsToUnit(joined.asCubic(joined.from, joined.to, tolerance.linear))
    } else {
        joined
    }
    return LoopPiece(clean, clean.from, clean.to, true, clean, totalLen, isStraight = false)
}

/** Builds a loft where one end is a single apex point (cone, pyramid, or ruled/skinned convergence to apex). */
private fun buildApexSkin(rings: List<OrientedRing>, spec: LoftSpec, loopIndex: Int): BuiltSkin? {
    val startApex = rings.first() is OrientedRing.Apex
    val endApex = rings.last() is OrientedRing.Apex
    if (startApex && endApex) return null
    return if (rings.size == 2) {
        val planar = (if (startApex) rings[1] else rings[0]) as OrientedRing.Loop
        val apex = (if (startApex) rings[0] else rings[1]) as OrientedRing.Apex
        buildTwoSectionApex(planar.loop, apex.position, startApex, spec, loopIndex)
    } else {
        val planars = rings.filterIsInstance<OrientedRing.Loop>().map { it.loop }
        val apexPos = (if (startApex) rings.first() else rings.last()) as OrientedRing.Apex
        val alignedPlanars = alignAndSubdivideLoops(planars, spec.tolerance, allowOneToOne = true) ?: return null
        buildMultiSectionApex(alignedPlanars, planars.map { it.frame }, apexPos.position to startApex, spec, loopIndex)
    }
}

private fun buildTwoSectionApex(loop: OrientedLoop, apex: Vec3, apexAtStart: Boolean, spec: LoftSpec, loopIndex: Int): BuiltSkin? {
    val tol = spec.tolerance
    tryAnalyticApexCone(loop, apex, apexAtStart, spec, loopIndex)?.let { return it }
    val half = 0.5
    val pieces = if (loop.pieces.size == 1) {
        splitClosedSinglePieceAtBreaks(loop.pieces.single(), listOf(0.0, half)) ?: return null
    } else {
        loop.pieces
    }
    val baseVertices = pieces.map { Vertex(it.startPoint) }
    val apexVertex = Vertex(apex)
    val baseEdges = pieces.indices.map { j -> pieces[j].makeEdge(baseVertices[j], baseVertices[(j + 1) % pieces.size]) }
    val rails = baseVertices.map { v ->
        if (apexAtStart) straightRailEdge(apexVertex, v, tol) else straightRailEdge(v, apexVertex, tol)
    }
    val sides = pieces.indices.map { j ->
        val next = (j + 1) % pieces.size
        val surface = apexFaceSurface(pieces[j], apex, apexAtStart)
        val faceLoop = if (apexAtStart) {
            Loop(listOf(Coedge(rails[next], true), baseEdges[j].reversed(), Coedge(rails[j], false)))
        } else {
            Loop(listOf(baseEdges[j], Coedge(rails[next], true), Coedge(rails[j], false)))
        }
        Face(surface, forward = true, listOf(faceLoop), FaceName("${spec.name}.${LoftRoles.side(loopIndex, j)}"))
    }
    val capLoop = Loop(baseEdges)
    return if (apexAtStart) BuiltSkin(null, capLoop, sides) else BuiltSkin(capLoop, null, sides)
}

private fun tryAnalyticApexCone(loop: OrientedLoop, apex: Vec3, apexAtStart: Boolean, spec: LoftSpec, loopIndex: Int): BuiltSkin? {
    val round = loop.raw as? ProfileLoop.Round ?: return null
    val tol = spec.tolerance
    val center = loop.frame.toWorld(Vec3(round.centre.x, round.centre.y, 0.0))
    val step = if (apexAtStart) center - apex else apex - center
    val axis = loop.frame.z
    val height = step dot axis
    if (height <= tol.linear || (step - axis * height).length > tol.linear) return null
    val along = round.counterclockwise
    val circle = Circle(Frame(center, loop.frame.x, loop.frame.y), round.radius)
    val baseVertex = Vertex(circle.point(0.0))
    val baseEdge = Edge(circle, 0.0, TWO_PI, baseVertex, baseVertex)
    val slope = if (apexAtStart) round.radius / height else -round.radius / height
    val cone = Cone(Frame(center, loop.frame.x, loop.frame.y), round.radius, slope)
    val sideLoop = Loop(listOf(Coedge(baseEdge, if (apexAtStart) !along else along)))
    val coneFace = Face(cone, forward = along, listOf(sideLoop), FaceName("${spec.name}.${LoftRoles.side(loopIndex, 0)}"))
    val capLoop = Loop(listOf(Coedge(baseEdge, along)))
    return if (apexAtStart) BuiltSkin(null, capLoop, listOf(coneFace)) else BuiltSkin(capLoop, null, listOf(coneFace))
}

private fun apexFaceSurface(piece: LoopPiece, apex: Vec3, apexAtStart: Boolean): Surface {
    if (piece.isStraight) {
        val a = piece.startPoint
        val b = piece.endPoint
        val n = if (apexAtStart) (b - a) cross (a - apex) else (b - a) cross (apex - a)
        return Plane(Frame.fromZ(a, n.normalized(), (b - a).normalized()))
    }
    val sp = piece.spline
    val net = sp.points.map { p -> if (apexAtStart) listOf(apex, p) else listOf(p, apex) }
    val weights = sp.weights?.map { w -> listOf(w, w) }
    return BSplineSurface(sp.degree, 1, sp.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
}

private fun buildMultiSectionApex(
    alignedPlanars: List<List<LoopPiece>>,
    frames: List<Frame>,
    apexInfo: Pair<Vec3, Boolean>,
    spec: LoftSpec,
    loopIndex: Int,
): BuiltSkin {
    val (apex, apexAtStart) = apexInfo
    val tol = spec.tolerance
    val pieceCount = alignedPlanars.first().size
    val planarVertices = alignedPlanars.map { list -> list.map { Vertex(it.startPoint) } }
    val apexVertex = Vertex(apex)
    val capIdx = if (apexAtStart) alignedPlanars.lastIndex else 0
    val capEdges = List(pieceCount) { j ->
        alignedPlanars[capIdx][j].makeEdge(planarVertices[capIdx][j], planarVertices[capIdx][(j + 1) % pieceCount])
    }
    val rawCompat = List(pieceCount) { j ->
        val baseCompat = makeCurvesCompatible(alignedPlanars.map { it[j].spline })
        val ref = if (apexAtStart) baseCompat.first() else baseCompat.last()
        val apexCurve = BSplineCurve(ref.degree, ref.knots, List(ref.points.size) { apex }, ref.weights)
        if (apexAtStart) listOf(apexCurve) + baseCompat else baseCompat + listOf(apexCurve)
    }
    val allCompat = unifyLoopWeightsForCurvedV(rawCompat, tol)
    val allFrames = if (apexAtStart) listOf(frames.first()) + frames else frames + listOf(frames.last())
    val schedule = buildLoopVSchedule(allCompat, emptyList(), spec)
    val surfaces = List(pieceCount) { j -> skinCompatibleCurves(allCompat[j], allFrames, schedule, spec) }
    val rails = List(pieceCount) { j ->
        val v0 = if (apexAtStart) apexVertex else planarVertices.first()[j]
        val v1 = if (apexAtStart) planarVertices.last()[j] else apexVertex
        railEdgeFromSurface(surfaces[j], v0, v1, tol)
    }
    val sides = List(pieceCount) { j ->
        val next = (j + 1) % pieceCount
        val faceLoop = if (apexAtStart) {
            Loop(listOf(Coedge(rails[next], true), capEdges[j].reversed(), Coedge(rails[j], false)))
        } else {
            Loop(listOf(capEdges[j], Coedge(rails[next], true), Coedge(rails[j], false)))
        }
        Face(surfaces[j], forward = true, listOf(faceLoop), FaceName("${spec.name}.${LoftRoles.side(loopIndex, j)}"))
    }
    val capLoop = Loop(capEdges)
    return if (apexAtStart) BuiltSkin(null, capLoop, sides) else BuiltSkin(capLoop, null, sides)
}

private fun clampCurve(curve: BSplineCurve): BSplineCurve {
    val p = curve.degree
    val from = curve.from
    val to = curve.to
    val isClamped = curve.knots.take(p + 1).all { it == from } && curve.knots.takeLast(p + 1).all { it == to }
    return if (isClamped) curve else curve.splitAt(from).second.splitAt(to).first
}

private fun normalizeKnotsToUnit(curve: BSplineCurve): BSplineCurve {
    val eps = 1e-15
    val from = curve.from
    val to = curve.to
    val span = to - from
    if (abs(from) <= eps && abs(to - 1.0) <= eps) return curve
    return curve.copy(knots = curve.knots.map { k -> ((k - from) / span).coerceIn(0.0, 1.0) })
}

private fun snapToExistingKnot(curve: BSplineCurve, t: Double, relSnap: Double): Double {
    val tol = (curve.to - curve.from) * relSnap
    return curve.knots.minByOrNull { abs(it - t) }?.takeIf { abs(it - t) <= tol } ?: t
}

private fun interiorKnots(curve: BSplineCurve): List<Double> = curve.knots.drop(curve.degree + 1).dropLast(curve.degree + 1)

/**
 * Ensures every curve in a curved-v loop has unit weights at both u-endpoints so rational and non-rational adjacent
 * faces always produce bit-for-bit identical shared lateral rails.
 */
private fun unifyLoopWeightsForCurvedV(allCompat: List<List<BSplineCurve>>, tolerance: Tolerance): List<List<BSplineCurve>> {
    val weightEps = 1e-9
    val tightFactor = 0.01
    return allCompat.map { pieceCurves ->
        val scaled = pieceCurves.map { c ->
            val w = c.weights
            if (w != null && abs(w.first() - w.last()) <= weightEps && abs(w.first() - 1.0) > weightEps) {
                val inv = 1.0 / w.first()
                c.copy(weights = w.map { it * inv })
            } else {
                c
            }
        }
        val unitEnds = scaled.all { c ->
            val w = c.weights ?: return@all true
            abs(w.first() - 1.0) <= weightEps && abs(w.last() - 1.0) <= weightEps
        }
        if (unitEnds) {
            scaled
        } else {
            makeCurvesCompatible(scaled.map { pinnedCubic(it, tolerance.linear * tightFactor) })
        }
    }
}

private fun pinnedCubic(curve: BSplineCurve, tol: Double): BSplineCurve {
    val cubic = curve.asCubic(curve.from, curve.to, tol)
    if (cubic.points.size < 2) return cubic
    val pts = listOf(curve.points.first()) + cubic.points.drop(1).dropLast(1) + curve.points.last()
    return cubic.copy(points = pts)
}

/** Exact compatibility: elevate every curve to max degree and merge knot vectors by Boehm knot insertion. */
private fun makeCurvesCompatible(curves: List<BSplineCurve>): List<BSplineCurve> {
    val norm = curves.map { normalizeKnotsToUnit(clampCurve(it)) }
    val targetDeg = norm.maxOf { it.degree }
    val anyRational = norm.any { it.weights != null }
    val elevated = norm.map { elevateCurveDegree(it, targetDeg) }
    val clusterEps = knotClusterEps(elevated)
    val mergedKnots = mergeInteriorKnots(elevated, clusterEps)
    return elevated.map { curve ->
        val refined = insertKnotsToMatch(curve, mergedKnots, clusterEps)
        if (anyRational && refined.weights == null) {
            refined.copy(weights = List(refined.points.size) { 1.0 })
        } else {
            refined
        }
    }
}

/** Exact degree elevation via Bezier decomposition, iterative degree+1 elevation, and reassembly. */
private fun elevateCurveDegree(curve: BSplineCurve, targetDegree: Int): BSplineCurve {
    if (curve.degree >= targetDegree) return curve
    val wIdx = 3
    val d = curve.degree
    val distinctInner = interiorKnots(curve).distinct()
    var bez = curve
    for (u in distinctInner) {
        val need = d - countInteriorKnotsNear(bez, u, 0.0)
        repeat(need.coerceAtLeast(0)) { bez = insertSingleKnot(bez, u) }
    }
    val segCount = distinctInner.size + 1
    val rational = bez.weights != null
    val homo = bez.points.indices.map { i ->
        val p = bez.points[i]
        val w = bez.weights?.get(i) ?: 1.0
        doubleArrayOf(p.x * w, p.y * w, p.z * w, w)
    }
    val raisedSegs = (0 until segCount).map { s ->
        var seg = homo.subList(s * d, s * d + d + 1)
        for (deg in d until targetDegree) {
            seg = elevateBezierByOne(seg, deg)
        }
        seg
    }
    val newHomo = raisedSegs.first() + raisedSegs.drop(1).flatMap { it.drop(1) }
    val newKnots = List(targetDegree + 1) { 0.0 } +
        distinctInner.flatMap { u -> List(targetDegree) { u } } +
        List(targetDegree + 1) { 1.0 }
    val newPts = newHomo.map { Vec3(it[0] / it[wIdx], it[1] / it[wIdx], it[2] / it[wIdx]) }
    val newWeights = if (rational) newHomo.map { it[wIdx] } else null
    return BSplineCurve(targetDegree, newKnots, newPts, newWeights)
}

private fun elevateBezierByOne(seg: List<DoubleArray>, degree: Int): List<DoubleArray> {
    val dims = 4
    return List(degree + 2) { i ->
        when (i) {
            0 -> seg.first()
            degree + 1 -> seg.last()
            else -> {
                val a = i.toDouble() / (degree + 1)
                val b = 1.0 - a
                DoubleArray(dims) { c -> seg[i - 1][c] * a + seg[i][c] * b }
            }
        }
    }
}

private fun knotClusterEps(curves: List<BSplineCurve>): Double {
    val maxEps = 1e-11
    val selfEps = 1e-13
    val quarter = 0.25
    var minGap = 1.0
    for (c in curves) {
        val distinct = mutableListOf<Double>()
        for (u in interiorKnots(c)) {
            if (distinct.isEmpty() || u - distinct.last() > selfEps) distinct.add(u)
        }
        for (u in distinct) minGap = min(minGap, min(u, 1.0 - u))
        for (i in 0 until distinct.lastIndex) minGap = min(minGap, distinct[i + 1] - distinct[i])
    }
    return min(maxEps, minGap * quarter)
}

private fun countInteriorKnotsNear(curve: BSplineCurve, u: Double, eps: Double): Int {
    val knots = curve.knots
    val from = curve.degree + 1
    val to = knots.size - curve.degree - 1
    if (from >= to) return 0
    val low = u - eps
    val high = u + eps
    var lo = from
    var hi = to
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (knots[mid] >= low) hi = mid else lo = mid + 1
    }
    var count = 0
    var i = lo
    while (i < to && knots[i] <= high) {
        count++
        i++
    }
    return count
}

private fun mergeInteriorKnots(curves: List<BSplineCurve>, clusterEps: Double): List<Pair<Double, Int>> {
    val values = curves.flatMap(::interiorKnots).sorted()
    val distinct = mutableListOf<Double>()
    for (u in values) {
        if (distinct.isEmpty() || u - distinct.last() > clusterEps) distinct.add(u)
    }
    return distinct.map { u ->
        val maxMult = curves.maxOf { c -> countInteriorKnotsNear(c, u, clusterEps) }
        u to maxMult
    }
}

private fun insertKnotsToMatch(curve: BSplineCurve, targetInner: List<Pair<Double, Int>>, clusterEps: Double): BSplineCurve {
    var cur = curve
    for ((u, targetMult) in targetInner) {
        val have = countInteriorKnotsNear(cur, u, clusterEps)
        repeat((targetMult - have).coerceAtLeast(0)) { cur = insertSingleKnot(cur, u) }
    }
    return cur
}

private fun knotSpanIndex(knots: List<Double>, degree: Int, pointCount: Int, u: Double): Int {
    var lo = degree
    var hi = pointCount
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (knots[mid] <= u) lo = mid + 1 else hi = mid
    }
    return (lo - 1).coerceIn(degree, pointCount - 1)
}

private fun insertKnotVector(knots: List<Double>, k: Int, u: Double): List<Double> {
    val next = ArrayList<Double>(knots.size + 1)
    for (i in 0..k) next.add(knots[i])
    next.add(u)
    for (i in k + 1 until knots.size) next.add(knots[i])
    return next
}

private fun insertSingleKnot(curve: BSplineCurve, u: Double): BSplineCurve {
    val k = knotSpanIndex(curve.knots, curve.degree, curve.points.size, u)
    val nextKnots = insertKnotVector(curve.knots, k, u)
    return if (curve.weights == null) {
        insertNonRationalKnot(curve, u, k, nextKnots)
    } else {
        insertRationalKnot(curve, u, k, nextKnots)
    }
}

private fun insertNonRationalKnot(curve: BSplineCurve, u: Double, k: Int, nextKnots: List<Double>): BSplineCurve {
    val p = curve.degree
    val knots = curve.knots
    val pts = curve.points
    val n = pts.size
    val nextPts = ArrayList<Vec3>(n + 1)
    for (i in 0..n) {
        nextPts.add(
            when {
                i <= k - p -> pts[i]
                i <= k -> {
                    val denom = knots[i + p] - knots[i]
                    val alpha = if (denom > 0.0) (u - knots[i]) / denom else 0.0
                    pts[i] * alpha + pts[i - 1] * (1.0 - alpha)
                }
                else -> pts[i - 1]
            },
        )
    }
    return BSplineCurve(p, nextKnots, nextPts, null)
}

private fun insertRationalKnot(curve: BSplineCurve, u: Double, k: Int, nextKnots: List<Double>): BSplineCurve {
    val p = curve.degree
    val knots = curve.knots
    val pts = curve.points
    val weights = checkNotNull(curve.weights)
    val n = pts.size
    val nextPts = ArrayList<Vec3>(n + 1)
    val nextWeights = ArrayList<Double>(n + 1)
    for (i in 0..n) {
        when {
            i <= k - p -> {
                nextPts.add(pts[i])
                nextWeights.add(weights[i])
            }
            i <= k -> {
                val denom = knots[i + p] - knots[i]
                val alpha = if (denom > 0.0) (u - knots[i]) / denom else 0.0
                val wCur = weights[i] * alpha
                val wPrev = weights[i - 1] * (1.0 - alpha)
                val w = wCur + wPrev
                nextPts.add((pts[i] * wCur + pts[i - 1] * wPrev) * (1.0 / w))
                nextWeights.add(w)
            }
            else -> {
                nextPts.add(pts[i - 1])
                nextWeights.add(weights[i - 1])
            }
        }
    }
    return BSplineCurve(p, nextKnots, nextPts, nextWeights)
}

/** Builds a single loop-wide v-parameterization, knot vector, chord scale and collocation matrix shared by all faces. */
private fun buildLoopVSchedule(allPieceCurves: List<List<BSplineCurve>>, frames: List<Frame>, spec: LoftSpec): LoopVSchedule {
    val m = allPieceCurves.first().size
    val totalPts = allPieceCurves.sumOf { it.first().points.size }
    val chords = (0 until m - 1).map { s ->
        val sum = allPieceCurves.sumOf { col ->
            col[s].points.indices.sumOf { i -> col[s].points[i].distanceTo(col[s + 1].points[i]) }
        }
        sum / totalPts
    }
    val totalChord = chords.sum()
    val params = computeLoopVParams(m, chords, frames, spec.tolerance)
    val hasStart = spec.startEnd is LoftEnd.Normal
    val hasEnd = spec.finishEnd is LoftEnd.Normal
    val cubicMax = 3
    return when {
        m == 2 && !hasStart && !hasEnd -> LoopVSchedule(params, totalChord, 1, listOf(0.0, 0.0, 1.0, 1.0), null)
        m == 2 -> LoopVSchedule(params, totalChord, cubicMax, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), null)
        spec.monotone -> {
            val knotsV = List(cubicMax + 1) { 0.0 } +
                params.drop(1).dropLast(1).flatMap { v -> List(cubicMax) { v } } +
                List(cubicMax + 1) { 1.0 }
            LoopVSchedule(params, totalChord, cubicMax, knotsV, null)
        }
        else -> {
            val kCount = m + (if (hasStart) 1 else 0) + (if (hasEnd) 1 else 0)
            val q = min(cubicMax, kCount - 1)
            val knotsV = averagedKnots(params, q, hasStart, hasEnd)
            val matrix = buildCollocationMatrix(params, q, knotsV, hasStart, hasEnd)
            LoopVSchedule(params, totalChord, q, knotsV, matrix)
        }
    }
}

/**
 * Uses exact axial height parameterization for parallel strictly monotonic planar sections so z(v) stays linear and
 * can never overshoot past either cap; falls back to centripetal spacing for curved/tilted spines.
 */
private fun computeLoopVParams(m: Int, chords: List<Double>, frames: List<Frame>, tolerance: Tolerance): List<Double> {
    if (m == 2) return listOf(0.0, 1.0)
    if (frames.size == m) {
        val axis = frames.first().z
        val parallel = frames.all { (it.z cross axis).length <= tolerance.angular }
        if (parallel) {
            val heights = frames.map { (it.origin - frames.first().origin) dot axis }
            val monotonic = (0 until m - 1).all { heights[it + 1] - heights[it] > tolerance.linear }
            if (monotonic) {
                val span = heights.last() - heights.first()
                return heights.mapIndexed { k, h ->
                    when (k) {
                        0 -> 0.0
                        m - 1 -> 1.0
                        else -> (h - heights.first()) / span
                    }
                }
            }
        }
    }
    val steps = chords.map { sqrt(it.coerceAtLeast(0.0)) }
    val totalStep = steps.sum()
    if (totalStep <= tolerance.linear || steps.any { it <= tolerance.linear }) {
        return List(m) { k -> k.toDouble() / (m - 1) }
    }
    return buildList {
        add(0.0)
        var acc = 0.0
        for (k in 0 until m - 2) {
            acc += steps[k]
            add(acc / totalStep)
        }
        add(1.0)
    }
}

private fun buildCollocationMatrix(
    params: List<Double>,
    degree: Int,
    knotsV: List<Double>,
    hasStart: Boolean,
    hasEnd: Boolean,
): Array<DoubleArray> {
    val m = params.size
    val kCount = m + (if (hasStart) 1 else 0) + (if (hasEnd) 1 else 0)
    val basisV = Basis(degree, knotsV)
    val matrix = Array(kCount) { DoubleArray(kCount) }
    var row = 0
    for (s in 0 until m) {
        val fn = basisV.at(params[s], order = 0)
        for (j in 0..degree) matrix[row][fn.span - degree + j] = fn[0, j]
        row++
    }
    if (hasStart) {
        val fn = basisV.at(0.0, order = 1)
        for (j in 0..degree) matrix[row][fn.span - degree + j] = fn[1, j]
        row++
    }
    if (hasEnd) {
        val fn = basisV.at(1.0, order = 1, before = true)
        for (j in 0..degree) matrix[row][fn.span - degree + j] = fn[1, j]
    }
    return matrix
}

private fun skinCompatibleCurves(
    curves: List<BSplineCurve>,
    frames: List<Frame>,
    schedule: LoopVSchedule,
    spec: LoftSpec,
): BSplineSurface {
    val m = curves.size
    val p = curves.first().degree
    val knotsU = curves.first().knots
    val nu = curves.first().points.size
    val rational = curves.any { it.weights != null }
    return when {
        m == 2 && schedule.degreeV == 1 -> {
            val net = List(nu) { i -> listOf(curves[0].points[i], curves[1].points[i]) }
            val weights = if (rational) {
                List(nu) { i -> listOf(curves[0].weights?.get(i) ?: 1.0, curves[1].weights?.get(i) ?: 1.0) }
            } else {
                null
            }
            BSplineSurface(p, 1, knotsU, schedule.knotsV, net, weights)
        }
        m == 2 -> skinTwoSectionHermite(curves, frames, schedule, spec, rational)
        spec.monotone -> skinMonotoneCubicHermite(curves, frames, schedule, spec, rational)
        else -> skinMultiSectionGlobal(curves, frames, schedule, spec, rational)
    }
}

/**
 * C1 shape-preserving piecewise cubic Hermite skinning (Fritsch-Carlson monotone slopes): interpolates every section
 * exactly without overshoot on rapid cross-section jumps or step changes.
 */
private fun skinMonotoneCubicHermite(
    curves: List<BSplineCurve>,
    frames: List<Frame>,
    schedule: LoopVSchedule,
    spec: LoftSpec,
    rational: Boolean,
): BSplineSurface {
    val nu = curves.first().points.size
    val startTan = (spec.startEnd as? LoftEnd.Normal)?.let { frames.first().z * (it.magnitude * schedule.totalChord) }
    val endTan = (spec.finishEnd as? LoftEnd.Normal)?.let { frames.last().z * (it.magnitude * schedule.totalChord) }
    val net = mutableListOf<List<Vec3>>()
    val weights = if (rational) mutableListOf<List<Double>>() else null
    for (i in 0 until nu) {
        val vals = monotoneColumnValues(curves, i, rational)
        val slopes = monotoneColumnSlopes(curves, i, vals, schedule.params, startTan to endTan)
        val (rowPts, rowW) = monotoneRowPoints(vals, slopes, schedule.params, rational)
        net.add(rowPts)
        if (rowW != null) weights?.add(rowW)
    }
    return BSplineSurface(curves.first().degree, schedule.degreeV, curves.first().knots, schedule.knotsV, net, weights)
}

private fun monotoneColumnValues(curves: List<BSplineCurve>, index: Int, rational: Boolean): Array<DoubleArray> {
    val dims = if (rational) 4 else 3
    return Array(dims) { c ->
        DoubleArray(curves.size) { k ->
            val p = curves[k].points[index]
            val w = if (rational) curves[k].weights?.get(index) ?: 1.0 else 1.0
            when (c) {
                0 -> p.x * w
                1 -> p.y * w
                2 -> p.z * w
                else -> w
            }
        }
    }
}

private fun monotoneColumnSlopes(
    curves: List<BSplineCurve>,
    index: Int,
    vals: Array<DoubleArray>,
    params: List<Double>,
    endTangents: Pair<Vec3?, Vec3?>,
): Array<DoubleArray> {
    val rational = vals.size > 3
    val w0 = if (rational) curves.first().weights?.get(index) ?: 1.0 else 1.0
    val wEnd = if (rational) curves.last().weights?.get(index) ?: 1.0 else 1.0
    return Array(vals.size) { c ->
        val fStart = endTangents.first?.let { tangentComponent(it, c) * w0 }
        val fEnd = endTangents.second?.let { tangentComponent(it, c) * wEnd }
        fritschCarlsonSlopes(params, vals[c], fStart, fEnd)
    }
}

private fun tangentComponent(v: Vec3, comp: Int): Double = when (comp) {
    0 -> v.x
    1 -> v.y
    2 -> v.z
    else -> 0.0
}

private fun monotoneRowPoints(
    vals: Array<DoubleArray>,
    slopes: Array<DoubleArray>,
    params: List<Double>,
    rational: Boolean,
): Pair<List<Vec3>, List<Double>?> {
    val three = 3.0
    val cubicPoints = 3
    val wIdx = 3
    val m = params.size
    val outSize = 1 + (m - 1) * cubicPoints
    val rowPts = ArrayList<Vec3>(outSize)
    val rowW = if (rational) ArrayList<Double>(outSize) else null
    fun emit(k: Int, scale: Double) {
        val x = vals[0][k] + slopes[0][k] * scale
        val y = vals[1][k] + slopes[1][k] * scale
        val z = vals[2][k] + slopes[2][k] * scale
        val w = if (rational) vals[wIdx][k] + slopes[wIdx][k] * scale else 1.0
        rowPts.add(Vec3(x / w, y / w, z / w))
        rowW?.add(w)
    }
    emit(0, 0.0)
    for (k in 0 until m - 1) {
        val third = (params[k + 1] - params[k]) / three
        emit(k, third)
        emit(k + 1, -third)
        emit(k + 1, 0.0)
    }
    return rowPts to rowW
}

private fun fritschCarlsonSlopes(x: List<Double>, y: DoubleArray, forcedStart: Double?, forcedEnd: Double?): DoubleArray {
    val m = y.size
    val three = 3.0
    val lastStep = m - 2
    val prevStep = lastStep - 1
    val h = DoubleArray(m - 1) { k -> x[k + 1] - x[k] }
    val d = DoubleArray(m - 1) { k -> (y[k + 1] - y[k]) / h[k] }
    val t = DoubleArray(m)
    for (k in 1 until m - 1) {
        t[k] = if (d[k - 1] * d[k] <= 0.0) {
            0.0
        } else {
            val w1 = 2.0 * h[k] + h[k - 1]
            val w2 = h[k] + 2.0 * h[k - 1]
            (w1 + w2) / (w1 / d[k - 1] + w2 / d[k])
        }
    }
    val rawStart = ((2.0 * h[0] + h[1]) * d[0] - h[0] * d[1]) / (h[0] + h[1])
    t[0] = forcedStart ?: if (d[0] * d[1] <= 0.0) d[0] else clampEndSlope(rawStart, d[0], three)
    val rawEnd = ((2.0 * h[lastStep] + h[prevStep]) * d[lastStep] - h[lastStep] * d[prevStep]) / (h[lastStep] + h[prevStep])
    t[m - 1] = forcedEnd ?: if (d[lastStep] * d[prevStep] <= 0.0) d[lastStep] else clampEndSlope(rawEnd, d[lastStep], three)
    return t
}

private fun clampEndSlope(raw: Double, secant: Double, limit: Double): Double = when {
    raw * secant <= 0.0 -> 0.0
    abs(raw) > limit * abs(secant) -> limit * secant
    else -> raw
}

private fun skinTwoSectionHermite(
    curves: List<BSplineCurve>,
    frames: List<Frame>,
    schedule: LoopVSchedule,
    spec: LoftSpec,
    rational: Boolean,
): BSplineSurface {
    val three = 3.0
    val half = 0.5
    val p = curves.first().degree
    val knotsU = curves.first().knots
    val nu = curves.first().points.size
    val n0 = frames.first().z
    val n1 = frames.last().z
    val chord = schedule.totalChord
    val startMag = (spec.startEnd as? LoftEnd.Normal)?.magnitude
    val endMag = (spec.finishEnd as? LoftEnd.Normal)?.magnitude
    val net = mutableListOf<List<Vec3>>()
    val weights = if (rational) mutableListOf<List<Double>>() else null
    for (i in 0 until nu) {
        val p0 = curves[0].points[i]
        val p3 = curves[1].points[i]
        val w0 = curves[0].weights?.get(i) ?: 1.0
        val w3 = curves[1].weights?.get(i) ?: 1.0
        val w1 = (2.0 * w0 + w3) / three
        val w2 = (w0 + 2.0 * w3) / three
        val p1Init = startMag?.let { mag -> p0 + n0 * (mag * chord * w0 / (three * w1)) }
        val p2Init = endMag?.let { mag -> p3 - n1 * (mag * chord * w3 / (three * w2)) }
        val p1 = p1Init ?: ((p0 + (p2Init ?: p3)) * half)
        val p2 = p2Init ?: ((p1 + p3) * half)
        net.add(listOf(p0, p1, p2, p3))
        weights?.add(listOf(w0, w1, w2, w3))
    }
    return BSplineSurface(p, schedule.degreeV, knotsU, schedule.knotsV, net, weights)
}

private fun skinMultiSectionGlobal(
    curves: List<BSplineCurve>,
    frames: List<Frame>,
    schedule: LoopVSchedule,
    spec: LoftSpec,
    rational: Boolean,
): BSplineSurface {
    val startMag = (spec.startEnd as? LoftEnd.Normal)?.magnitude
    val endMag = (spec.finishEnd as? LoftEnd.Normal)?.magnitude
    val input = SkinSolveInput(curves, frames, schedule, startMag, endMag)
    val solved = solveSkinNet(input, rational)
    if (solved != null) {
        return BSplineSurface(curves.first().degree, schedule.degreeV, curves.first().knots, schedule.knotsV, solved.first, solved.second)
    }
    val tightFactor = 0.01
    val nonRat = makeCurvesCompatible(curves.map { pinnedCubic(it, spec.tolerance.linear * tightFactor) })
    val fallback = solveSkinNet(input.copy(curves = nonRat), rational = false)
        ?: fail(FailureKind.INVALID_RESULT, "could not solve smooth loft interpolation system")
    return BSplineSurface(nonRat.first().degree, schedule.degreeV, nonRat.first().knots, schedule.knotsV, fallback.first, null)
}

private fun solveSkinNet(input: SkinSolveInput, rational: Boolean): Pair<List<List<Vec3>>, List<List<Double>>?>? {
    val matrix = input.schedule.matrix ?: return null
    val rhs = assembleSkinRhs(input, matrix.size, rational)
    val sol = solveLinearSystem(matrix, rhs) ?: return null
    return unpackSolvedNet(sol, input.curves.first().points.size, rational)
}

private fun assembleSkinRhs(input: SkinSolveInput, kCount: Int, rational: Boolean): Array<DoubleArray> {
    val curves = input.curves
    val nu = curves.first().points.size
    val dims = if (rational) 4 else 3
    val rhs = Array(kCount) { DoubleArray(nu * dims) }
    curves.forEachIndexed { s, curve ->
        for (i in 0 until nu) {
            val w = if (rational) curve.weights?.get(i) ?: 1.0 else 1.0
            writeRhsEntry(rhs[s], i * dims, curve.points[i] * w, if (rational) w else null)
        }
    }
    var row = curves.size
    input.startMag?.let { mag ->
        writeEndTangentRhs(rhs[row++], curves.first(), input.frames.first().z * (mag * input.schedule.totalChord), rational)
    }
    input.endMag?.let { mag ->
        writeEndTangentRhs(rhs[row], curves.last(), input.frames.last().z * (mag * input.schedule.totalChord), rational)
    }
    return rhs
}

private fun writeEndTangentRhs(row: DoubleArray, curve: BSplineCurve, tangent: Vec3, rational: Boolean) {
    val dims = if (rational) 4 else 3
    for (i in curve.points.indices) {
        val w = if (rational) curve.weights?.get(i) ?: 1.0 else 1.0
        writeRhsEntry(row, i * dims, tangent * w, if (rational) 0.0 else null)
    }
}

private fun writeRhsEntry(row: DoubleArray, offset: Int, v: Vec3, weight: Double?) {
    val wOff = 3
    row[offset] = v.x
    row[offset + 1] = v.y
    row[offset + 2] = v.z
    if (weight != null) row[offset + wOff] = weight
}

private fun unpackSolvedNet(sol: Array<DoubleArray>, nu: Int, rational: Boolean): Pair<List<List<Vec3>>, List<List<Double>>?>? {
    val dims = if (rational) 4 else 3
    val wOff = 3
    val minWeight = 1e-4
    val kCount = sol.size
    val net = mutableListOf<List<Vec3>>()
    val weights = if (rational) mutableListOf<List<Double>>() else null
    for (i in 0 until nu) {
        val rowPts = mutableListOf<Vec3>()
        val rowW = if (rational) mutableListOf<Double>() else null
        for (k in 0 until kCount) {
            val off = i * dims
            val w = if (rational) sol[k][off + wOff] else 1.0
            if (rational && w <= minWeight) return null
            rowPts.add(Vec3(sol[k][off] / w, sol[k][off + 1] / w, sol[k][off + 2] / w))
            rowW?.add(w)
        }
        net.add(rowPts)
        if (rowW != null) weights?.add(rowW)
    }
    return net to weights
}

private fun averagedKnots(params: List<Double>, degree: Int, startTan: Boolean, endTan: Boolean): List<Double> {
    val uBar = buildList {
        if (startTan) add(0.0)
        addAll(params)
        if (endTan) add(1.0)
    }
    val interior = (1 until uBar.size - degree).map { j ->
        (j until j + degree).sumOf { uBar[it] } / degree
    }
    return List(degree + 1) { 0.0 } + interior + List(degree + 1) { 1.0 }
}

/** Dense partial-pivoting Gaussian elimination solving A * X = B for multiple right-hand sides. */
private fun solveLinearSystem(matrix: Array<DoubleArray>, rhs: Array<DoubleArray>): Array<DoubleArray>? {
    val singularEps = 1e-14
    val n = matrix.size
    val a = Array(n) { matrix[it].copyOf() }
    val b = Array(n) { rhs[it].copyOf() }
    for (p in 0 until n) {
        val pivot = findPivotRow(a, p)
        if (abs(a[pivot][p]) <= singularEps) return null
        if (pivot != p) {
            a[p] = a[pivot].also { a[pivot] = a[p] }
            b[p] = b[pivot].also { b[pivot] = b[p] }
        }
        eliminateColumn(a, b, p)
    }
    return backSubstitute(a, b)
}

private fun findPivotRow(a: Array<DoubleArray>, col: Int): Int {
    var pivot = col
    var maxVal = abs(a[col][col])
    for (r in col + 1 until a.size) {
        val v = abs(a[r][col])
        if (v > maxVal) {
            maxVal = v
            pivot = r
        }
    }
    return pivot
}

private fun eliminateColumn(a: Array<DoubleArray>, b: Array<DoubleArray>, p: Int) {
    val n = a.size
    val cols = b.first().size
    val rowP = a[p]
    val rhsP = b[p]
    val diag = rowP[p]
    var lastCol = p
    for (c in p + 1 until n) {
        if (rowP[c] != 0.0) lastCol = c
    }
    for (r in p + 1 until n) {
        val rowR = a[r]
        val f = rowR[p] / diag
        if (f == 0.0) continue
        for (c in p + 1..lastCol) rowR[c] -= f * rowP[c]
        val rhsR = b[r]
        for (c in 0 until cols) rhsR[c] -= f * rhsP[c]
    }
}

private fun backSubstitute(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> {
    val n = a.size
    val cols = b.first().size
    val x = Array(n) { DoubleArray(cols) }
    for (r in n - 1 downTo 0) {
        val rowR = a[r]
        val diag = rowR[r]
        val rhsR = b[r]
        val outR = x[r]
        var lastCol = r
        for (k in r + 1 until n) {
            if (rowR[k] != 0.0) lastCol = k
        }
        for (c in 0 until cols) {
            var sum = rhsR[c]
            for (k in r + 1..lastCol) sum -= rowR[k] * x[k][c]
            outR[c] = sum / diag
        }
    }
    return x
}

/** Precomputed cumulative span arc lengths of a B-spline for O(log spans) arc-length parameter inversion. */
internal class ArcLengthMap(val curve: BSplineCurve) {
    private val breaks: DoubleArray
    private val cumulative: DoubleArray
    val totalLength: Double

    init {
        val knots = curve.knots
        var count = 0
        for (i in knots.indices) {
            if (i == 0 || knots[i] != knots[i - 1]) count++
        }
        val distinct = DoubleArray(count)
        var out = 0
        for (i in knots.indices) {
            if (i == 0 || knots[i] != knots[i - 1]) distinct[out++] = knots[i]
        }
        breaks = distinct
        val spanCount = (count - 1).coerceAtLeast(0)
        cumulative = DoubleArray(spanCount + 1)
        var acc = 0.0
        for (i in 0 until spanCount) {
            acc += spanArcLength(curve, distinct[i], distinct[i + 1])
            cumulative[i + 1] = acc
        }
        totalLength = acc
    }

    fun parameterAt(targetLength: Double): Double {
        if (targetLength <= 0.0) return curve.from
        val spanCount = breaks.size - 1
        if (spanCount <= 0) return curve.to
        var lo = 0
        var hi = spanCount - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cumulative[mid + 1] >= targetLength) hi = mid else lo = mid + 1
        }
        val len = cumulative[lo + 1] - cumulative[lo]
        return bisectSpanArcLength(curve, breaks[lo], breaks[lo + 1], (targetLength - cumulative[lo]).coerceIn(0.0, len))
    }
}

private fun curveArcLength(curve: BSplineCurve): Double {
    val knots = curve.knots
    var total = 0.0
    for (i in 0 until knots.lastIndex) {
        val a = knots[i]
        val b = knots[i + 1]
        if (b > a) total += spanArcLength(curve, a, b)
    }
    return total
}

private fun spanArcLength(curve: BSplineCurve, a: Double, b: Double): Double {
    if (b <= a) return 0.0
    val half = 0.5
    val mid = (a + b) * half
    val spanHalf = (b - a) * half
    var sum = 0.0
    for (i in GAUSS_5_NODES.indices) {
        sum += GAUSS_5_WEIGHTS[i] * curve.derivative(mid + spanHalf * GAUSS_5_NODES[i]).length
    }
    return sum * spanHalf
}

private fun bisectSpanArcLength(curve: BSplineCurve, a: Double, b: Double, need: Double): Double {
    val steps = 36
    val half = 0.5
    var lo = a
    var hi = b
    repeat(steps) {
        val mid = (lo + hi) * half
        if (spanArcLength(curve, a, mid) < need) lo = mid else hi = mid
    }
    return (lo + hi) * half
}

private val GAUSS_5_NODES = doubleArrayOf(
    0.0,
    -0.5384693101056831,
    0.5384693101056831,
    -0.9061798459386640,
    0.9061798459386640,
)

private val GAUSS_5_WEIGHTS = doubleArrayOf(
    128.0 / 225.0,
    0.4786286704993665,
    0.4786286704993665,
    0.2369268850561891,
    0.2369268850561891,
)
