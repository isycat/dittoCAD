package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.OpeningCorners
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaperedRimsTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT

    private fun ring(slope: Double, sweep: Double, bottom: Double = 0.0): Body {
        val section = listOf(Vec2(6.0, bottom), Vec2(10.0, bottom), Vec2(10.0, 7.5), Vec2(10.0 - slope / 2, 8.0), Vec2(6.0, 8.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), side, axis, sweep, "part").orThrow()
    }

    private fun open(body: Body) = setOf(body.faces.single { it.surface is Plane && it.bounds.min.z > 7.5 }.name)

    @Test
    fun offsetBevelEndsOnTheCylinderOverTheWholeArc() {
        for (sweep in listOf(2 * PI, PI)) {
            for (slope in listOf(1.0, 0.5, 2.0)) {
                val part = ring(slope, sweep)
                val volume = checkedProperties(part).volume - removed(slope, sweep)
                val shell = Shells.shell(part, t, open(part), "shell").orThrow()
                val cavity = assertNotNull(DeMorganShell.hollow(part, t, open(part), "inside", fit))
                assertNear(volume, checkedProperties(shell).volume)
                assertNear(volume, checkedProperties(cavity).volume)
            }
        }
    }

    // The half ring loses a strip of width t at its diameter. Integrate the remaining circular segment up the bevel.
    private fun removed(slope: Double, sweep: Double): Double {
        val a = 10.0 - t
        val b = 10.0 - slope / 2 - t * sqrt(1 + slope * slope)
        val depth = (a - b) / slope
        fun area(r: Double) = if (sweep > PI) PI * r * r else r * r * acos(t / r) - t * sqrt(r * r - t * t)
        fun integral(r: Double) = if (sweep > PI) {
            PI * r * r * r / 3
        } else {
            (r * r * r * acos(t / r) - 2 * t * r * sqrt(r * r - t * t) + t * t * t * acosh(r / t)) / 3
        }
        return (7.5 - depth) * area(a) + (integral(a) - integral(b)) / slope - 7.5 * area(6.0 + t)
    }

    @Test
    fun anOutsideTaperReachesTheOffsetShoulder() {
        val section = listOf(Vec2(1.0, -4.0), Vec2(3.0, -4.0), Vec2(4.0, 0.0), Vec2(7.0, 0.0), Vec2(7.0, 3.0), Vec2(1.0, 3.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val part = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "hub").orThrow()
        val taper = part.faces.single { it.surface is Cone }
        val cone = taper.surface as Cone
        val shoulder = part.faces.single { it.surface is Plane && abs(it.bounds.min.z) <= fit.linear }
        val low = (Vec3.Z * -4.0 - cone.frame.origin) dot cone.frame.z
        val high = (Vec3.ZERO - cone.frame.origin) dot cone.frame.z
        val span = minOf(low, high)..maxOf(low, high)
        val scale = sqrt(1.0 + cone.slope * cone.slope)
        val expected = 4.0 - t / (scale + abs(cone.slope))
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r - t * scale, y), Vec2(r, y))
        }
        val outline = end(span.start) + end(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { group.facesOn(it).also { seen++ } }
            val result = rims.joined(taper, span, outline, t)
            val moved = result.single { abs(it.x - expected) < fit.linear }
            assertNear(t, cone.frame.origin.z + moved.y * cone.frame.z.z)
            val opened = TaperedRims(setOf(shoulder.name), fit, group::facesOn)
            assertEquals(outline, opened.joined(taper, span, outline, t))
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun aRecessMeetsItsFloorWhereBothOffsetsMeet() {
        val section = listOf(Vec2(4.0, -5.0), Vec2(39.0, -5.0), Vec2(39.0, 4.0), Vec2(36.0, 4.0), Vec2(12.0, 0.0), Vec2(4.0, 0.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val part = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "dish").orThrow()
        val taper = part.faces.single { it.surface is Cone }
        val cone = taper.surface as Cone
        val floor = part.faces.single { it.surface is Plane && abs(it.bounds.min.z) <= fit.linear }
        val base = part.faces.single { it.surface is Plane && it.bounds.min.z < -t }
        val shell = assertNotNull(DeMorganShell.hollow(part, t, setOf(base.name), "shell", fit))
        val slope = abs(cone.slope)
        val expected = 12.0 + t / (sqrt(1.0 + slope * slope) + slope)
        val circles = shell.edges.mapNotNull { it.curve as? Circle }
        val join = circles.single { abs(it.radius - expected) < fit.linear }
        assertNear(-t, join.frame.origin.z)
        val neck = (Vec3.ZERO - cone.frame.origin) dot cone.frame.z
        val lip = (Vec3.Z * 4.0 - cone.frame.origin) dot cone.frame.z
        val span = minOf(neck, lip)..maxOf(neck, lip)
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r, y), Vec2(r + t * sqrt(1.0 + slope * slope), y))
        }
        val outline = end(span.start) + end(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val result = rims.joined(taper, span, outline, t)
            val moved = result.single { abs(it.x - expected) < fit.linear }
            assertNear(-t, cone.frame.origin.z + moved.y * cone.frame.z.z)
            val opened = TaperedRims(setOf(floor.name), fit, body::facesOn)
            assertEquals(outline, opened.joined(taper, span, outline, t))
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun twoConesShareOneOffsetCircle() {
        val section = listOf(Vec2(4.0, 0.0), Vec2(12.0, 0.0), Vec2(13.0, 1.0), Vec2(19.0, 2.0), Vec2(4.0, 2.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val part = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "rim").orThrow()
        val tapers = TaperedRims(emptySet(), fit, part::facesOn)
        val cones = part.faces.filter { it.surface is Cone }
        assertEquals(2, cones.size)
        val height = 1.0 + t * (sqrt(37.0) - sqrt(2.0)) / 5.0
        val radius = 12.0 + height - t * sqrt(2.0)
        for (face in cones) {
            val cone = face.surface as Cone
            val ends = face.edges.map { ((it.curve as Circle).frame.origin - cone.frame.origin) dot cone.frame.z }
            val span = ends.min()..ends.max()
            fun end(y: Double): List<Vec2> {
                val r = cone.radius + cone.slope * y
                return listOf(Vec2(r - t * sqrt(1.0 + cone.slope * cone.slope), y), Vec2(r, y))
            }
            val outline = end(span.start) + end(span.endInclusive).asReversed()
            val result = tapers.joined(face, span, outline, t)
            val join = result.single { abs(it.x - radius) < fit.linear }
            assertNear(height, cone.frame.origin.z + join.y * cone.frame.z.z)
        }
    }

    @Test
    fun aPlaneOffTheAxisDoesNotBoundARevolvedSector() {
        val block = box(24.0, 12.0, 10.0, Vec3(-12.0, 1.0, -1.0), "clip")
        val clipped = Booleans.intersect(ring(1.0, 2 * PI), block).orThrow()
        val bevel = clipped.faces.single { it.surface is Cone }
        assertNull(TaperedRims(open(clipped), fit, clipped::facesOn).section(bevel, t))
    }

    @Test
    fun aClosedEndStillMeetsTheCylinderAtTheTrueOffset() {
        val part = ring(1.0, PI)
        val bevel = part.faces.single { it.surface is Cone }
        val cone = bevel.surface as Cone
        val section = assertNotNull(TaperedRims(emptySet(), fit, part::facesOn).section(bevel, t))
        val profile = section.profile.outer as ProfileLoop.Path
        val points = profile.segments.map { it.end }
        val height = points.filter { it.x == 10.0 - t }.minOf { cone.frame.origin.z + it.y * cone.frame.z.z }
        assertNear(7.5 - t * (sqrt(2.0) - 1.0), height)
        assertNear(PI, section.sweep)
    }

    @Test
    fun aClosedBevelExtendsToTheDisplacedShaftEvenWithNoOpenedFace() {
        val section = listOf(Vec2(6.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 8.0), Vec2(6.5, 8.0), Vec2(6.0, 7.5))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val bore = Solids.revolve(Profile.polygon(section), side, axis, PI, "inside").orThrow()
        val step = box(12.0, 12.0, 1.0, Vec3(0.0, -1.0, 7.5), "step")
        val interrupted = Booleans.subtract(ring(1.0, PI), step).orThrow()
        for (part in listOf(ring(1.0, 2 * PI), bore, interrupted)) {
            val bevel = part.faces.single { it.surface is Cone }
            val cone = bevel.surface as Cone
            val h = (Vec3.Z * 7.5 - cone.frame.origin) dot cone.frame.z
            val span = h..(h + 0.5)
            val shift = t * sqrt(2.0)
            fun end(y: Double): List<Vec2> {
                val r = cone.radius + cone.slope * y
                return if (bevel.forward) listOf(Vec2(r - shift, y), Vec2(r, y)) else listOf(Vec2(r, y), Vec2(r + shift, y))
            }
            val outline = end(span.start) + end(span.endInclusive).asReversed()
            if (!bevel.forward) {
                val shaft = part.faces.single { !it.forward && it.surface is Cylinder }
                val opened = TaperedRims(setOf(shaft.name), fit, part::facesOn)
                assertEquals(outline, opened.joined(bevel, span, outline, t))
            }
            val counts = listOf(10, 1000).map { count ->
                val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
                val body = Body(part.faces + boxes)
                var seen = 0
                val rims = TaperedRims(emptySet(), fit) { edge ->
                    seen++
                    body.facesOn(edge)
                }
                val point = rims.joined(bevel, span, outline, t).minBy { it.y }
                assertNear(7.5 - t * (sqrt(2.0) - 1.0), cone.frame.origin.z + point.y * cone.frame.z.z)
                assertNear(if (bevel.forward) 10.0 - t else 6.0 + t, point.x)
                seen
            }
            assertEquals(listOf(2, 2), counts)
        }
    }

    @Test
    fun aShortShaftEndsBeforeTheOffsetCrossing() {
        val part = ring(1.0, PI, 7.4)
        val bevel = part.faces.single { it.surface is Cone }
        val rims = TaperedRims(emptySet(), fit, part::facesOn)
        assertNull(rims.section(bevel, t))
        val cone = bevel.surface as Cone
        val h = (Vec3.Z * 7.5 - cone.frame.origin) dot cone.frame.z
        val shift = t * sqrt(2.0)
        val outline = listOf(Vec2(10.0 - shift, h), Vec2(10.0, h), Vec2(9.5, h + t), Vec2(9.5 - shift, h + t))
        assertEquals(outline, rims.joined(bevel, h..(h + t), outline, t))
    }

    @Test
    fun threeNewTrimsMeetAtTheOpeningWithoutMovingTheSupports() {
        val part = ring(1.0, PI)
        val base = part.faces.single { it.surface is Plane && it.bounds.max.z < t }
        val arc = base.edges.maxBy { (it.curve as? Circle)?.radius ?: 0.0 }
        val v = arc.startVertex
        val error = Tolerance(linear = 0.001)
        val shifted = Vertex(v.position + Vec3.Z * (error.linear / 2.0))
        val changed = part.edgesEnding(v).associateWith { e ->
            val start = if (e.startVertex === v) shifted else e.startVertex
            val end = if (e.endVertex === v) shifted else e.endVertex
            val stem = base !in part.facesOn(e)
            val a = if (stem && start === shifted) e.curve.parameter(start.position) else e.start
            val b = if (stem && end === shifted) e.curve.parameter(end.position) else e.end
            Edge(e.curve, a, b, start, end)
        }
        val cut = part.faces.map { face ->
            face.withLoops(face.loops.map { loop -> Loop(loop.coedges.map { Coedge(changed[it.edge] ?: it.edge, it.forward) }) })
        }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "box$it").faces }
            val body = Body(cut + others)
            var seen = 0
            val result = OpeningCorners(part, body, error).trimmed(setOf(base.name)) { corner ->
                body.edgesEnding(corner).also { seen += it.size }
            }
            val face = assertNotNull(result.faceNamed(base.name))
            val restored = face.edges.single { it.curve === arc.curve }.startVertex
            assertNear(0.0, restored.position.distanceTo(v.position))
            assertEquals(3, result.edgesEnding(restored).size)
            assertEquals(changed.keys.map { it.curve }.toSet(), result.edgesEnding(restored).map { it.curve }.toSet())
            seen
        }
        assertEquals(listOf(3, 3), counts)
    }

    @Test
    fun aConsumedRoundLetsTheTaperMeetTheOffsetBore() {
        val foot = Vec2(4.0, 0.0)
        val path = ProfileLoop.Path(
            foot,
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.LineTo(Vec2(8.0, 5.15)),
                Segment.LineTo(Vec2(5.55, 5.15)),
                Segment.LineTo(Vec2(4.05, 3.15)),
                Segment.ArcTo(Vec2(4.0, 3.0), Vec2(4.25, 3.0), true),
                Segment.LineTo(foot),
            ),
        )
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val full = Solids.revolve(Profile(path), frame, axis, 2 * PI, "rim").orThrow()
        val through = box(2.0, 20.0, 8.0, Vec3(-1.0, -10.0, -1.0), "through")
        val part = Booleans.subtract(full, through).orThrow()
        val tapers = part.faces.filter { it.surface is Cone }
        assertEquals(2, tapers.size)
        val cone = tapers.first().surface as Cone
        val heights = listOf(3.15, 5.15).map { (it - cone.frame.origin.z) * cone.frame.z.z }
        val span = heights.min()..heights.max()
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r, y), Vec2(r + t * 1.25, y))
        }
        val outline = end(span.start) + end(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val joined = assertNotNull(rims.atBore(tapers, cone, span, outline, t))
            val join = joined.single { abs(it.x - 4.5) <= fit.linear }
            val height = cone.frame.origin.z + join.y * cone.frame.z.z
            assertNear(3.15 + (4.5 - 4.05 - 1.25 * t) / 0.75, height)
            assertNear(t, join.x - 4.0)
            assertNear(t, (join.x - 4.05 - (height - 3.15) * 0.75) / 1.25)
            assertNull(rims.atBore(tapers, cone, span, outline, 0.125))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aCircularBoreWrittenAsASplineStillMeetsTheOffsetCountersink() {
        val section = listOf(Vec2(1.5, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 4.5), Vec2(3.0, 4.5), Vec2(1.5, 3.0))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stock = Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "hole").orThrow()
        val tube = stock.faces.single { it.surface is Cylinder && !it.forward }
        val bevel = stock.faces.single { it.surface is Cone }
        val cone = bevel.surface as Cone
        val circle = Circle(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 1.5).asSpline(0.0, 2 * PI, fit.linear)
        val rows = circle.points.map { listOf(it, it + Vec3.Z * 3.0) }
        val weights = circle.weights?.map { listOf(it, it) }
        val surface = BSplineSurface(circle.degree, 1, circle.knots, listOf(0.0, 0.0, 1.0, 1.0), rows, weights)
        val spline = Face(surface, false, tube.loops, tube.name)
        val (a, b) = tube.loops.map { it.coedges.single() }
        val from = a.startVertex
        val to = b.startVertex
        val line = Line(from.position, (to.position - from.position).normalized())
        val seam = Edge(line, 0.0, from.position.distanceTo(to.position), from, to)
        val loop = Loop(listOf(a, Coedge(seam, true), b, Coedge(seam, false)))
        val seamed = spline.withLoops(listOf(loop))
        val part = stock.faces.map { if (it === tube) spline else it }
        val end = listOf(3.0, 4.5).map { (it - cone.frame.origin.z) * cone.frame.z.z }
        val span = end.min()..end.max()
        fun rim(h: Double): List<Vec2> {
            val r = cone.radius + cone.slope * h
            return listOf(Vec2(r, h), Vec2(r + t * sqrt(2.0), h))
        }
        val profile = rim(span.start) + rim(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(part + others)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { group.facesOn(it).also { seen++ } }
            val result = rims.joined(bevel, span, profile, t)
            val meet = result.single { abs(it.x - 2.0) <= fit.linear }
            val sewn = TaperedRims(emptySet(), fit) { edge -> group.facesOn(edge).map { if (it === spline) seamed else it } }
            assertEquals(result, sewn.joined(bevel, span, profile, t))
            assertNear(3.0 - t * (sqrt(2.0) - 1.0), cone.frame.origin.z + meet.y * cone.frame.z.z)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun eachSectorOfACountersinkReachesItsInsetFloor() {
        val section = listOf(Vec2(1.0, -4.0), Vec2(9.0, -4.0), Vec2(9.0, 1.0), Vec2(6.0, 1.0), Vec2(5.0, 0.0), Vec2(1.0, 0.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val dish = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "dish").orThrow()
        val square = box(9.0, 9.0, 4.0, Vec3(-4.5, -4.5, -2.0), "socket")
        val part = Booleans.subtract(dish, square).orThrow()
        val walls = part.faces.filter { it.surface is Cone }
        assertTrue(walls.size >= 4)
        val cone = walls.first().surface as Cone
        val heights = listOf(0.0, 1.0).map { (it - cone.frame.origin.z) * cone.frame.z.z }
        val span = heights.min()..heights.max()
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r, y), Vec2(r + t * sqrt(2.0), y))
        }
        val profile = end(span.start) + end(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val cut = assertNotNull(rims.atBore(walls, cone, span, profile, t))
            val join = cut.single { abs(it.x - (5.0 + t * (sqrt(2.0) - 1.0))) <= fit.linear }
            assertNear(-t, cone.frame.origin.z + join.y * cone.frame.z.z)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun coneAndRoundShareTheDisplacedTangentCircle() {
        val foot = Vec2(10.0, 0.0)
        val path = ProfileLoop.Path(
            foot,
            listOf(
                Segment.LineTo(Vec2(13.0, 4.0)),
                Segment.ArcTo(Vec2(13.5, 5.5), Vec2(11.0, 5.5), true),
                Segment.LineTo(Vec2(6.0, 5.5)),
                Segment.LineTo(Vec2(6.0, 0.0)),
                Segment.LineTo(foot),
            ),
        )
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val half = Solids.revolve(Profile(path), side, axis, PI, "half").orThrow()
        val full = Solids.revolve(Profile(path), side, axis, 2 * PI, "rim").orThrow()
        val slot = box(18.0, 30.0, 4.0, Vec3(-9.0, -15.0, 3.0), "slot")
        val split = Booleans.subtract(full, slot).orThrow()
        val through = box(18.0, 30.0, 8.0, Vec3(-9.0, -15.0, -1.0), "through")
        val sectors = Booleans.subtract(full, through).orThrow()
        assertEquals(2, split.faces.count { it.surface is Torus })
        assertEquals(2, sectors.faces.count { it.surface is Cone })
        val tail = Solids.extrude(Profile(path), side, t, "tail").orThrow()
        val continued = Booleans.union(half, tail).orThrow()
        for (part in listOf(half, full, split, sectors, continued)) {
            val tapers = part.faces.filter { it.surface is Cone }
            val taper = tapers.first()
            val rounds = part.faces.filter { it.surface is Torus }
            val cone = taper.surface as Cone
            val ends = taper.edges.mapNotNull { it.curve as? Circle }.map { (it.frame.origin - cone.frame.origin) dot cone.frame.z }
            val span = ends.min()..ends.max()
            fun end(y: Double): List<Vec2> {
                val r = cone.radius + cone.slope * y
                return listOf(Vec2(r - t * 5 / 4, y), Vec2(r, y))
            }
            val outline = end(span.start) + end(span.endInclusive).asReversed()
            val counts = listOf(10, 1000).map { count ->
                val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
                val body = Body(part.faces + boxes)
                var seen = 0
                val rims = TaperedRims(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
                fun joined(at: TaperedRims) = if (tapers.size == 1) {
                    at.joined(taper, span, outline, t)
                } else {
                    at.joined(tapers, cone, span, outline)
                }
                val points = joined(rims)
                val join = points.single { abs(it.x - (13.0 - t * 4 / 5)) < fit.linear }
                assertNear(4.0 + t * 3 / 5, cone.frame.origin.z + join.y * cone.frame.z.z)
                for (round in rounds) {
                    val opened = TaperedRims(setOf(round.name), fit, body::facesOn)
                    assertEquals(if (part === continued) points else outline, joined(opened))
                    if (part === continued) {
                        val roll = part.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 2.5) <= fit.linear } == true }
                        val both = TaperedRims(setOf(round.name, roll.name), fit, body::facesOn)
                        assertEquals(outline, joined(both))
                    }
                }
                seen
            }
            val expected = tapers.size + rounds.size
            assertEquals(listOf(expected, expected), counts)
        }
    }

    @Test
    fun windowOffsetKeepsItsAngleOnlyBetweenTangentSides() {
        val start = Vec2(6.0, 0.0)
        val origin = Vec2(0.0, 0.0)
        val window = ProfileLoop.Path(
            start,
            listOf(
                Segment.ArcTo(Vec2(0.0, 6.0), origin, true),
                Segment.ArcTo(Vec2(0.0, 2.0), Vec2(0.0, 4.0), true),
                Segment.ArcTo(Vec2(2.0, 0.0), origin, false),
                Segment.ArcTo(start, Vec2(4.0, 0.0), true),
            ),
        )
        val profile = Profile(ProfileLoop.Round(origin, 10.0, true), listOf(window.reversed()))
        val part = Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 5.0, "window").orThrow()
        val sector = part.faces.single { (it.surface as? Cylinder)?.radius == 6.0 }
        val sides = part.facesBeside(sector).filter { it.surface is Cylinder }
        assertEquals(2, sides.size)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
            assertTrue(rims.followsCylinderSides(sector))
            for (side in sides) {
                val opened = TaperedRims(setOf(side.name), fit, body::facesOn)
                assertFalse(opened.followsCylinderSides(sector))
            }
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun aHalfRingReadsTheSameSixNeighboursAmongOtherSolids() {
        val part = ring(1.0, PI)
        val bevel = part.faces.single { it.surface is Cone }
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val rims = TaperedRims(open(part), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            assertNear(PI, assertNotNull(rims.section(bevel, t)).sweep)
            seen
        }
        assertEquals(listOf(6, 6), counts)
    }
}
