package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.WiderEnds
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WiderEndsTest {
    private val part = RaisedSector()
    private val d = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val arc = part.corner.edge

    @Test
    fun aChamferEndsOnTheFlanksPastTheFourWayCorners() {
        val made = Blends.chamfer(part.body, listOf(arc), d, "bevel").orThrow()
        val before = checkedProperties(part.body).volume
        val dz = d / sqrt(1.0 + part.slope * part.slope)
        val centroid = part.radius + (dz * part.slope - d) / 3.0
        val expected = part.turn * centroid * d * dz / 2.0
        assertEquals(expected, checkedProperties(made).volume - before, tolerance.linear * before)
        assertEquals(part.body.faces.size + 1, made.faces.size)
        assertSame(part.body.answers, made.descent?.from)
        assertSame(part.back, made.faceCalled(part.back.name))
    }

    @Test
    fun aChamferEndsOnTheFlanksOfACylindricalSeat() {
        val collar = RaisedSector(Seat.CYLINDER)
        val before = checkedProperties(collar.body).volume
        val made = Blends.chamfer(collar.body, listOf(collar.corner.edge), d, "bevel").orThrow()
        val dr = d / sqrt(1.0 + collar.slope * collar.slope)
        val centroid = collar.radius - dr / 3.0
        val expected = collar.turn * centroid * d * dr / 2.0
        assertEquals(expected, checkedProperties(made).volume - before, tolerance.linear * before)
        assertSame(collar.body.answers, made.descent?.from)
        assertSame(collar.back, made.faceCalled(collar.back.name))
    }

    @Test
    fun aCylinderCutKeepsOnlyTheOldCornerGap() {
        val collar = RaisedSector(Seat.CYLINDER)
        val original = collar.start
        val patch = original.surface as BSplineSurface
        val gap = tolerance.linear / collar.slope
        val shifted = patch.net.map { row -> row.map { it + Vec3.Y * gap } }
        val shelf = BSplineSurface(patch.degreeU, patch.degreeV, patch.knotsU, patch.knotsV, shifted)
        val side = Face(shelf, original.forward, original.loops, original.name, original.origins)
        val stock = carriedBody(collar.body, mapOf(original to listOf(side)), emptyList())
        assertTrue(stock.fit > tolerance.linear)
        val made = Blends.chamfer(stock, listOf(collar.corner.edge), d, "bevel").orThrow()
        assertTrue(BodyCheck.soundSince(made, listOf(stock), tolerance))
        val before = MassProperties.of(stock).volume
        val dr = d / sqrt(1.0 + collar.slope * collar.slope)
        val expected = collar.turn * (collar.radius - dr / 3.0) * d * dr / 2.0
        assertEquals(expected, MassProperties.of(made).volume - before, tolerance.linear * before)
    }

    @Test
    fun mirroredFlanksFillTheSameVolume() {
        fun volume(edge: Edge) = checkedProperties(Blends.chamfer(part.body, listOf(edge), d, "fill").orThrow()).volume
        assertEquals(volume(part.foot), volume(part.otherFoot), tolerance.linear)
    }

    @Test
    fun chamferSplitsTheSharedCircleAndKeepsTheSeatFlat() {
        val before = checkedProperties(part.body).volume
        val made = Blends.chamfer(part.body, listOf(part.foot), d, "fill").orThrow()
        assertTrue(checkedProperties(made).volume > before)
        assertEquals(part.body.faces.size + 1, made.faces.size)
        val kept = assertNotNull(made.faceCalled(part.seat.name))
        assertSame(part.seat.surface, kept.surface)
        assertEquals(part.seat.edges.size + 1, kept.edges.size)
        assertTrue(kept.edges.all { it.curve is Circle })
        val old = part.seat.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
        val split = kept.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().single { it !in old }
        val point = split.position
        assertEquals(part.radius, point.length, tolerance.linear)
        assertEquals(0.0, point.z, tolerance.linear)
        val line = part.foot.curve
        assertEquals(d, line.point(line.parameter(point)).distanceTo(point), tolerance.linear)
    }

    @Test
    fun theEndFollowsBothSurfacesWhenTheOldSplineMissesTheirIntersection() {
        val foot = part.foot
        val old = part.start.edges.single { it !== foot && it.startVertex === foot.startVertex }
        val bow = old.midpoint + Vec3.Y * 0.006
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val curve = BSplineCurve(2, knots, listOf(old.startVertex.position, bow, old.endVertex.position))
        val side = Edge(curve, 0.0, 1.0, old.startVertex, old.endVertex)
        val modified = part.body.facesOn(old).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === old) Coedge(side, it.forward) else it })
            }
            listOf(face.withLoops(loops))
        }
        val stock = carriedBody(part.body, modified, emptyList())
        val plain = Blends.chamfer(part.body, listOf(foot), d, "fill").orThrow()
        val made = Blends.chamfer(stock, listOf(foot), d, "fill").orThrow()
        assertEquals(checkedProperties(plain).volume, checkedProperties(made).volume, tolerance.linear)
        val left = assertNotNull(made.faceCalled(part.start.name))
        val cone = assertNotNull(made.faceCalled(FaceName("wall")))
        val seam = left.edges.single { it in cone.edges }
        assertEquals(0.0, left.surface.signedDistance(seam.midpoint), tolerance.linear)
        assertEquals(0.0, cone.surface.signedDistance(seam.midpoint), tolerance.linear)
    }

    @Test
    fun splittingARimFindsTheSameTurnsWithDistantFaces() {
        fun turns(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val before = BlendWork.turns
            val made = Blends.chamfer(group, listOf(part.foot), d, "fill").orThrow()
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return BlendWork.turns - before
        }
        val small = turns(10)
        assertTrue(small > 0)
        assertEquals(small, turns(1000))
    }

    @Test
    fun supportSearchVisitsOnlyTheTwoEnds() {
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var asked = 0
            val ends = WiderEnds(group, tolerance) {
                asked++
                assertTrue(it === arc.startVertex || it === arc.endVertex)
                group.edgesEnding(it)
            }
            val result = ends.made(arc, d) { extended ->
                val first = assertNotNull(extended.faceCalled(part.start.name)).surface as BSplineSurface
                assertTrue(first.spanU.start < part.radius)
                assertNull(WiderEnds(extended, tolerance).supports(arc, d))
                Blends.chamfer(extended, listOf(arc), d, "bevel").orThrow()
            }
            val made = assertNotNull(result)
            assertSame(group.answers, made.descent?.from)
            assertSame(distant, made.faceCalled(distant.name))
            assertSame(part.back, made.faceCalled(part.back.name))
            assertNull(ends.supports(part.bottom.edge, d))
            return asked
        }
        assertEquals(2, visits(10))
        assertEquals(2, visits(1000))
    }
}

private enum class Seat {
    PLANE,
    CYLINDER,
}

private class RaisedSector(shape: Seat = Seat.PLANE) {
    private val upright = shape == Seat.CYLINDER
    val radius = 5.0
    val slope = 0.5
    val turn = PI / 2
    private val outside = 8.0
    private val high = 2.0
    private val low = -2.0
    private val base = -4.0
    private val lip = radius + high * slope
    private val frame = Frame.WORLD

    private fun radiusAt(r: Double, h: Double) = if (upright) radius - h else r

    private fun heightAt(r: Double, h: Double) = if (upright) r - radius else h

    private fun point(radial: Vec3, r: Double, h: Double) = radial * radiusAt(r, h) + Vec3.Z * heightAt(r, h)

    private fun level(h: Double) = frame.copy(origin = Vec3.Z * h)

    private fun line(from: Vertex, to: Vertex): Coedge {
        val span = to.position - from.position
        return Coedge(Edge(Line(from.position, span.normalized()), 0.0, span.length, from, to), true)
    }

    private fun arc(r: Double, h: Double, span: ClosedFloatingPointRange<Double>, from: Vertex, to: Vertex) =
        Coedge(Edge(Circle(level(heightAt(r, h)), radiusAt(r, h)), span.start, span.endInclusive, from, to), true)

    private inner class Side(angle: Double) {
        private val radial = Vec3(cos(angle), sin(angle), 0.0)
        val foot = Vertex(point(radial, radius, 0.0))
        val tip = Vertex(point(radial, lip, high))
        val top = Vertex(point(radial, outside, high))
        val floor = Vertex(point(radial, outside, low))
        val up = line(foot, tip)
        val over = line(tip, top)
        val back = line(foot, floor)
        val outer = line(floor, top)

        fun flank(forward: Boolean, label: String): Face {
            val span = listOf(radius, outside + high)
            val levels = listOf(low, high)
            val net = span.map { r -> levels.map { z -> point(radial, r, z) } }
            val surface = BSplineSurface(1, 1, span.flatMap { listOf(it, it) }, levels.flatMap { listOf(it, it) }, net)
            val loop = Loop(listOf(back, outer, over.reversed(), up.reversed()))
            return Face(surface, forward, listOf(if (forward) loop else loop.reversed()), FaceName(label))
        }
    }

    private val left = Side(0.0)
    private val right = Side(turn)
    val foot = left.back.edge
    val otherFoot = right.back.edge
    val start = left.flank(true, "left")
    private val finish = right.flank(false, "right")
    val corner = arc(radius, 0.0, 0.0..turn, left.foot, right.foot)
    private val rest = arc(radius, 0.0, turn..2 * PI, right.foot, left.foot)
    private val rim = arc(lip, high, 0.0..turn, left.tip, right.tip)
    private val outer = arc(outside, high, 0.0..turn, left.top, right.top)
    private val returnArc = arc(outside, low, turn..2 * PI, right.floor, left.floor)
    private val under = Vertex(point(Vec3.X, outside, base))
    val bottom = arc(outside, base, 0.0..2 * PI, under, under)
    private val rise = Loop(listOf(corner.reversed(), left.up, rim, right.up.reversed()))
    private val roof = Loop(listOf(outer, right.over.reversed(), rim.reversed(), left.over))
    private val drop = Loop(listOf(returnArc, left.back.reversed(), rest.reversed(), right.back))
    private val side = Loop(listOf(outer, right.outer.reversed(), returnArc, left.outer)).reversed()
    private val wall = Face(Cone(frame, radius, if (upright) -1 / slope else slope), false, listOf(rise), FaceName("wall"))
    private val decline = if (upright) -low / (outside - radius) else (outside - radius) / low
    val back = Face(Cone(frame, radius, decline), !upright, listOf(drop), FaceName("back"))
    private val seatLoop = Loop(listOf(corner, rest))
    private val restOfBody = if (upright) cylindrical() else flat()
    val seat = restOfBody.first()
    val body = Body(listOf(wall, back, start, finish) + restOfBody)

    private fun flat(): List<Face> {
        val face = Face(Plane(frame), true, listOf(seatLoop), FaceName("seat"))
        val crown = Face(Plane(level(high)), true, listOf(roof), FaceName("crown"))
        val baseDisc = Face(Plane(level(base)), false, listOf(Loop(listOf(bottom.reversed()))), FaceName("base"))
        val drum = Face(Cylinder(frame, outside), true, listOf(side, Loop(listOf(bottom))), FaceName("outside"))
        return listOf(face, crown, baseDisc, drum)
    }

    private fun cylindrical(): List<Face> {
        fun ring(h: Double): Coedge {
            val at = Vertex(point(Vec3.X, 0.0, h))
            return arc(0.0, h, 0.0..2 * PI, at, at)
        }
        val inner = ring(0.0)
        val outerRing = ring(base)
        val face = Face(Cylinder(frame, radius), false, listOf(seatLoop, Loop(listOf(inner.reversed()))), FaceName("seat"))
        val crown = Face(Cylinder(frame, radius - high), false, listOf(roof), FaceName("crown"))
        val mantle = listOf(Loop(listOf(bottom.reversed())), Loop(listOf(outerRing)))
        val drum = Face(Cylinder(frame, radius - base), true, mantle, FaceName("outside"))
        val lid = Face(Plane(level(outside - radius)), true, listOf(Loop(listOf(bottom)), side), FaceName("lid"))
        val floor = listOf(Loop(listOf(outerRing.reversed())), Loop(listOf(inner)))
        val baseDisc = Face(Plane(level(-radius)), false, floor, FaceName("base"))
        return listOf(face, crown, drum, lid, baseDisc)
    }
}
