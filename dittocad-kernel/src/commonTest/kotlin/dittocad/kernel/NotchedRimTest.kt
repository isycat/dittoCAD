package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.NotchedRim
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.RoundLand
import dittocad.kernel.construct.Shells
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NotchedRimTest {
    private val name = FaceName("wall1/1")
    private val tolerance = Tolerance.DEFAULT
    private val rim = Rim()
    private val body = rim.body()

    private val spine = assertNotNull(body.faceCalled(name)).edges.single { edge ->
        body.facesOn(edge).any { it.name == FaceName("wall1/-1") }
    }

    @Test
    fun chamferAcrossANotchJoinsTheTwoShoulders() {
        val before = checkedProperties(body).volume
        val made = Blends.chamfer(body, listOf(spine), rim.rounding, "edge").orThrow()

        // Height between the two rounds and the cone integrated over the triangular section.
        val error = tolerance.linear * rim.height * rim.outside
        assertEquals(0.40889099, checkedProperties(made).volume - before, error)
        assertEquals(body.faces.size, made.faces.size)
        assertSame(made.faceNamed(FaceName("round0")), assertNotNull(made.faceNamed(FaceName("round1"))))
        val bevel = assertNotNull(made.faceCalled(FaceName("edge[wall1/-1|wall1/1]")))
        assertTrue(bevel.surface is Plane)
        assertEquals(4, bevel.edges.size)
        assertNear(rim.shoulder + rim.rounding * sqrt(3.0) / 2, bevel.edges.first().midpoint.x)
        val notch = NotchedRim(body, tolerance)
        assertNull(notch.chamfer(spine, rim.base - rim.shoulder, "edge"))
        assertNull(notch.chamfer(spine, rim.rounding * 2, "edge"))
    }

    @Test
    fun chamferAsksOnlyTheTwoFlanksForTheirNeighbours() {
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * rim.outside, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val rimEdit = NotchedRim(group, tolerance) { face ->
                visited++
                assertTrue(face in body.faces)
                group.facesBeside(face)
            }
            val made = assertNotNull(rimEdit.chamfer(spine, rim.rounding, "edge"))
            assertSame(distant, made.faceCalled(distant.name))
            return visited
        }
        assertEquals(2, reads(10))
        assertEquals(2, reads(1000))
    }

    @Test
    fun aFlankCrossesTheRimOrBothBevels() {
        val before = checkedProperties(body).volume
        val error = tolerance.linear * rim.height * rim.outside
        listOf(-1, 1).forEach { sign ->
            val wall = FaceName("wall1/$sign")
            val face = assertNotNull(body.faceCalled(wall))
            val step = face.normalAt(face.bounds.center) * rim.rounding
            val joined = Shells.shiftFace(body, wall, step).orThrow()
            val deeper = Shells.shiftFace(body, wall, -step).orThrow()

            // Angular widths integrated against radius times the height between shoulders.
            assertEquals(0.52756176, checkedProperties(joined).volume - before, error)
            assertEquals(-1.34580951, checkedProperties(deeper).volume - before, error)
            assertEquals(body.faces.size - 4, joined.faces.size)
            assertEquals(body.faces.size - 1, deeper.faces.size)
            assertNull(joined.faceNamed(wall))
            assertNull(joined.faceNamed(FaceName("wall1/${-sign}")))
            assertSame(joined.faceNamed(FaceName("cylinder0")), assertNotNull(joined.faceNamed(FaceName("cylinder1"))))
            val kept = assertNotNull(deeper.faceCalled(wall))
            assertEquals(6, kept.edges.size)
            assertTrue(kept.surface is Plane)
            assertNear(-rim.rounding, (kept.edges.first().midpoint - face.edges.first().midpoint) dot step.normalized())
            val cut = if (sign > 0) 1 else 0
            assertNull(deeper.faceNamed(FaceName("cylinder$cut")))
            val corner = assertNotNull(deeper.faceCalled(FaceName("round$cut")))
            assertEquals(3, corner.edges.size)
        }
    }

    @Test
    fun aFlankStillOnItsShoulderDoesNotLoseItsWalls() {
        val move = NotchedRim(body, tolerance)
        assertNull(move.moved(name, rim.rounding / 2))
        assertNull(move.moved(name, 0.0))
        assertNull(move.moved(FaceName("topDisc"), rim.rounding))
    }

    @Test
    fun theNotchReadsOnlyItsWallsAndTheLandThatGoes() {
        fun reads(count: Int): List<Int> {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * rim.outside, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            return listOf(rim.rounding, -rim.rounding).map { shift ->
                var visited = 0
                val mover = NotchedRim(group, tolerance) { face ->
                    visited++
                    assertTrue(face in body.faces)
                    group.facesBeside(face)
                }
                val result = assertNotNull(mover.moved(name, shift))
                assertSame(distant, result.faceCalled(distant.name))
                visited
            }
        }
        assertEquals(listOf(2, 3), reads(10))
        assertEquals(listOf(2, 3), reads(1000))
    }

    @Test
    fun aLandEndsAtTheCrestOrTheBottomOfItsNotches() {
        val before = checkedProperties(body).volume
        val half = rim.pitch / 2 + PI / 3
        val h = rim.shoulder / 2
        val crest = h / cos(half)

        // The circular sector between flanks less the two segments beyond them.
        fun area(r: Double) = (half - acos(h / r)) * r * r + h * sqrt(r * r - h * h)

        val expectedAdded = rim.height * (area(crest) - area(rim.outside))
        val expectedRemoved = rim.height * (area(rim.outside) - area(rim.shoulder))
        val error = tolerance.linear * rim.height * rim.outside
        listOf(0, 1).forEach { index ->
            val land = FaceName("cylinder$index")
            val added = Shells.moveFace(body, land, rim.rounding).orThrow()
            val cut = Shells.moveFace(body, land, -rim.rounding).orThrow()
            assertEquals(expectedAdded, checkedProperties(added).volume - before, error)
            assertEquals(expectedRemoved, before - checkedProperties(cut).volume, error)
            assertEquals(body.faces.size + 1, added.faces.size)
            assertEquals(body.faces.size + 4, cut.faces.size)
            assertNull(added.faceNamed(land))
            val lowered = assertNotNull(cut.faceNamed(land))
            assertNear(rim.shoulder, (lowered.surface as Cylinder).radius)
            listOf(FaceName("wall$index/1"), FaceName("wall${index + 1}/-1")).forEach { wall ->
                assertEquals(2, cut.facesAnswering(wall).size)
                assertEquals(1, added.facesAnswering(wall).size)
            }
            listOf(FaceName("round$index"), FaceName("top")).forEach { shoulder ->
                assertSame(body.faceCalled(shoulder), added.faceCalled(shoulder))
                assertSame(body.faceCalled(shoulder), cut.faceCalled(shoulder))
            }
        }
    }

    @Test
    fun aLandFindsBothFlanksAndTheirOtherEnds() {
        fun reads(count: Int): List<Int> {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * rim.outside, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            return listOf(rim.rounding, -rim.rounding).map { shift ->
                var visited = 0
                val mover = RoundLand(group, tolerance) { edge ->
                    visited++
                    assertTrue(edge in body.edges)
                    group.facesOn(edge)
                }
                val result = assertNotNull(mover.moved(FaceName("cylinder1"), shift))
                assertSame(distant, result.faceCalled(distant.name))
                visited
            }
        }
        assertEquals(listOf(6, 6), reads(10))
        assertEquals(listOf(6, 6), reads(1000))
    }
}

private class Rim {
    val shoulder = 16.5
    val rounding = 0.5
    val height = 3.0
    val pitch = 2 * PI / 150
    val angle = 80 * PI / 180
    val taper = tan(angle)
    val core = 14.0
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

    fun body(): Body {
        val cuts = listOf(-pitch, 0.0, pitch, PI).mapIndexed { i, a -> Valley(a, i) }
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
            Face(Plane(frame(lowZ)), false, listOf(circle(low.reversed())), FaceName("bottomDisc")),
            Face(Plane(frame(highZ)), true, listOf(circle(high)), FaceName("topDisc")),
        )
        return Body(lands.flatMap { listOf(it.before.left.face, it.before.right.face, it.wall, it.toe) } + rest)
    }
}
