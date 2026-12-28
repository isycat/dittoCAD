package dittocad.kernel

import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.hollowUnderGrooves
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FoldedRimTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun offsetFlanksReplaceNarrowLandsBetweenCones() {
        for ((count, expected) in listOf(16 to 32.82255836206, 24 to 27.67608661325)) {
            val rim = FoldedWheel(count)
            val solid = rim.body()
            val before = checkedProperties(solid).volume
            for (name in listOf("cylinder0", "round1")) {
                val opened = FaceName(name)
                val made = Shells.shell(solid, rim.rounding, setOf(opened), "inside").orThrow()
                val volume = checkedProperties(made).volume

                // Polygon area times height plus the integral of each cone over its transition to a flat.
                assertEquals(expected, before - volume, fit.linear * rim.outside * rim.height)
                assertEquals(2, made.shells.size)
                assertNotNull(made.faceCalled(FaceName("inside.wall0/-1")))
            }
        }
    }

    @Test
    fun onlyTheFlanksOfTheSelectedWheelAreRead() {
        val rim = FoldedWheel(16)
        val wheel = rim.body()
        val known = wheel.faces.toSet()

        fun reads(count: Int, wall: Double): Pair<Int, Double> {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * rim.outside, 2.0 * it, 0.0), "box$it") }
            val group = Body(wheel.faces + others.flatMap { it.faces })
            var hits = 0
            val made = hollowUnderGrooves(wheel, FaceName("cylinder0"), wall, "inside", fit) { face ->
                check(face in known)
                hits++
                group.facesBeside(face)
            }
            val volume = checkedProperties(assertNotNull(made)).volume
            check(hits > 0)
            return hits to (wheel.properties.volume - volume)
        }
        for (wall in listOf(rim.rounding, 0.51)) {
            val small = reads(10, wall)
            assertEquals(small, reads(1000, wall))
            if (wall == rim.rounding) assertEquals(32.82255836206, small.second, fit.linear * rim.outside * rim.height)
        }
    }

    @Test
    fun roundEndsStayBeyondTheFlanksAsTheWallChanges() {
        val solid = FoldedWheel(24).body()
        val before = checkedProperties(solid).volume
        val removed = listOf(0.49, 0.5, 0.51, 0.52).map { wall ->
            val inside = hollowUnderGrooves(solid, FaceName("round1"), wall, "inside", fit)
            val made = assertNotNull(inside)
            assertEquals(2, made.shells.size)
            before - checkedProperties(made).volume
        }
        assertEquals(27.67608661325, removed[1], fit.linear)
        assertEquals(removed.sortedDescending(), removed)
    }

    @Test
    fun aVanishingNeckLeavesItsRoundClippedAtTheEndPlane() {
        val rim = FoldedWheel(24, core = 1.4)
        val wheel = rim.body(withNeck = true)
        val before = checkedProperties(wheel).volume
        val wall = 0.51
        val made = Shells.shell(wheel, wall, setOf(FaceName("round1")), "inside").orThrow()
        val cavity = before - checkedProperties(made).volume
        check(cavity > 0.0 && made.shells.size == 2)
        val round = made.faces.single { (it.surface as? Torus)?.major == rim.neckRound && it.forward }
        val rise = wall - rim.neckLength
        val radius = rim.neckFillet + wall
        val edge = round.edges.map { (it.curve as Circle).radius }.min()
        assertEquals(rim.neckRound - sqrt(radius * radius - rise * rise), edge, fit.linear)
    }

    @Test
    fun aSurvivingLandStillNeedsItsOwnWall() {
        val rim = FoldedWheel(12)
        val solid = rim.body()
        assertNull(hollowUnderGrooves(solid, FaceName("cylinder0"), rim.rounding, "inside", fit))
    }
}

private class FoldedWheel(val count: Int, val core: Double = 1.0) {
    val shoulder = 2.5
    val rounding = 0.5
    val height = 3.0
    val pitch = 2 * PI / count
    val angle = 80 * PI / 180
    val taper = tan(angle)
    val neckRound = 1.25
    val neckFillet = 0.1
    val neckLength = 0.5
    val outside = shoulder + rounding
    val base = shoulder + rounding * cos(angle)
    val roof = shoulder - rounding * cos(angle)
    val bottom = -rounding * sin(angle)
    val top = height - bottom
    val borders = RoundBorders(Tolerance.DEFAULT)
    fun frame(z: Double) = Frame.WORLD.copy(origin = Vec3.Z * z)
    fun radial(a: Double) = Vec3(cos(a), sin(a), 0.0)
    fun at(r: Double, a: Double, z: Double) = Vertex(radial(a) * r + Vec3.Z * z)
    val lower = Torus(frame(0.0), shoulder, rounding)
    val upper = Torus(frame(height), shoulder, rounding)
    val floor = Cone(frame(bottom), base, taper)
    val cap = Cone(frame(top), roof, taper)
    val side = Cylinder(frame(0.0), outside)

    fun ring(radius: Double, z: Double): Coedge {
        val v = at(radius, 0.0, z)
        return Coedge(Edge(Circle(frame(z), radius), 0.0, 2 * PI, v, v), true)
    }

    fun up(a: Vertex, b: Vertex) = Coedge(Edge(Line(a.position, Vec3.Z), 0.0, b.position.z - a.position.z, a, b), true)

    fun trace(plane: Plane, surface: Surface, a: Vertex, b: Vertex): Coedge {
        val curve = checkNotNull(borders.crossing(plane, surface, a, b))
        return checkNotNull(borders.between(curve, a, b))
    }

    inner class Valley(val a: Double, val id: Int) {
        val bottomTip = at(shoulder, a, bottom + (shoulder - base) / taper)
        val topTip = at(shoulder, a, height + rounding)
        val spine = up(bottomTip, topTip)
        val left = Wall(-1)
        val right = Wall(1)

        inner class Wall(val sign: Int) {
            val normal = radial(a - sign * PI / 3)
            val plane = Plane(Frame.fromZ(bottomTip.position, normal))
            fun end(r: Double, z: Double) = at(r, a + sign * (acos(shoulder / (2 * r)) - PI / 3), z)
            val foot = end(base, bottom)
            val lo = end(outside, 0.0)
            val hi = end(outside, height)
            val rail = up(lo, hi)
            val down = trace(plane, floor, bottomTip, foot)
            val rise = trace(plane, lower, foot, lo)
            val over = trace(plane, upper, topTip, hi)
            val loop = Loop(listOf(down, rise, rail, over.reversed(), spine.reversed()))
            val face = Face(plane, true, listOf(if (sign > 0) loop else loop.reversed()), FaceName("wall$id/$sign"))
        }
    }

    inner class Land(val before: Valley, val after: Valley) {
        val a = before.right
        val b = after.left
        val back = FaceName("cylinder${before.id}")
        val corner = FaceName("round${before.id}")
        fun arc(r: Double, z: Double, from: Vertex, to: Vertex) = checkNotNull(borders.between(Circle(frame(z), r), from, to))

        val bottomArc = arc(base, bottom, a.foot, b.foot)
        val midArc = arc(outside, 0.0, a.lo, b.lo)
        val topArc = arc(outside, height, a.hi, b.hi)
        val wall = Face(side, true, listOf(Loop(listOf(midArc, b.rail, topArc.reversed(), a.rail.reversed()))), back)
        val toe = Face(lower, true, listOf(Loop(listOf(bottomArc, b.rise, midArc.reversed(), a.rise.reversed()))), corner)
    }

    private fun neck(low: Coedge, high: Coedge, lowZ: Double, highZ: Double): List<Face> {
        val root = lowZ - neckFillet
        val foot = root - neckLength
        val neck = neckRound - neckFillet
        val bore = 0.05
        val a = ring(neckRound, lowZ)
        val b = ring(neck, root)
        val c = ring(neck, foot)
        val d = ring(bore, foot)
        val e = ring(bore, highZ)
        fun band(surface: Surface, forward: Boolean, start: Coedge, end: Coedge, name: String) =
            Face(surface, forward, listOf(Loop(listOf(start.reversed())), Loop(listOf(end))), FaceName(name))

        return listOf(
            band(Plane(frame(lowZ)), false, low, a, "shoulder"),
            band(Torus(frame(root), neckRound, neckFillet, seam = 0.0), false, a, b, "fillet"),
            band(Cylinder(frame(root), neck), true, b, c, "neck"),
            band(Plane(frame(foot)), false, c, d, "foot"),
            band(Cylinder(frame(foot), bore), false, d, e, "bore"),
            band(Plane(frame(highZ)), true, e, high, "roof"),
        )
    }

    fun body(withNeck: Boolean = false): Body {
        val cuts = List(count) { i -> Valley(i * pitch, i) }
        val lands = (cuts + cuts.first()).zipWithNext { a, b -> Land(a, b) }
        val seam = ring(roof, top)
        val lowZ = bottom + (core - base) / taper
        val highZ = top + (core - roof) / taper
        val low = ring(core, lowZ)
        val high = ring(core, highZ)
        fun circle(c: Coedge) = Loop(listOf(c))
        val topLoop = Loop(lands.flatMap { listOf(it.before.left.over.reversed(), it.a.over, it.topArc) })
        val lowLoop = Loop(lands.flatMap { listOf(it.before.left.down.reversed(), it.a.down, it.bottomArc) })
        val rest = listOf(
            Face(upper, true, listOf(topLoop, circle(seam.reversed())), FaceName("top")),
            Face(cap, false, listOf(circle(seam), circle(high.reversed())), FaceName("cap")),
            Face(floor, true, listOf(lowLoop.reversed(), circle(low)), FaceName("base")),
        )
        val hub = if (withNeck) {
            neck(low, high, lowZ, highZ)
        } else {
            listOf(
                Face(Plane(frame(lowZ)), false, listOf(circle(low.reversed())), FaceName("bottomDisc")),
                Face(Plane(frame(highZ)), true, listOf(circle(high)), FaceName("topDisc")),
            )
        }
        return Body(lands.flatMap { listOf(it.before.left.face, it.before.right.face, it.wall, it.toe) } + rest + hub)
    }
}
