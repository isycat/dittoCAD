package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.construct.BoreRecess
import dittocad.kernel.construct.BoreRow
import dittocad.kernel.construct.BoreStrip
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PlanarPath
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoreRowTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 1.5
    private val old = 0.25
    private val depth = 4.0
    private val cove = 0.5
    private val distance = 3.0
    private val picked = FaceName("lip0")

    private fun plate(): Body {
        val start = Vec2(-6.0, -depth)
        val sides = listOf(
            Segment.LineTo(Vec2(5.0, -depth)),
            Segment.LineTo(Vec2(5.0, cove)),
            Segment.LineTo(Vec2(distance + cove, cove)),
            Segment.ArcTo(Vec2(distance, 0.0), Vec2(distance, cove), false),
            Segment.LineTo(Vec2(start.x, 0.0)),
            Segment.LineTo(start),
        )
        val frame = Frame(Vec3(-5.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), frame, 10.0, "block").orThrow()
    }

    private fun pocket(): Body {
        val stock = box(14.0, 15.0, depth + 2.0, Vec3(-7.0, -9.0, -depth), "block")
        val reach = distance + cove
        val start = Vec2(1.0 + reach, 0.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(1.0, reach), Vec2(1.0, 0.0), true),
            Segment.LineTo(Vec2(-2.5, reach)),
            Segment.ArcTo(Vec2(-2.5 - reach, 0.0), Vec2(-2.5, 0.0), true),
            Segment.LineTo(Vec2(-2.5 - reach, -4.0)),
            Segment.ArcTo(Vec2(-2.5, -4.0 - reach), Vec2(-2.5, -4.0), true),
            Segment.LineTo(Vec2(1.0, -4.0 - reach)),
            Segment.ArcTo(Vec2(start.x, -4.0), Vec2(1.0, -4.0), true),
            Segment.LineTo(start),
        )
        val cut = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, 3.0, "pocket").orThrow()
        val open = Booleans.subtract(stock, cut).orThrow()
        val shelf = open.faces.single { it.surface is Plane && it.edges.all { e -> abs(e.midpoint.z) < fit.linear } }
        return Blends.fillet(open, shelf.edges, cove, "cove").orThrow()
    }

    private inner class Bores(val roll: Double) {
        val major = roll + radius
        val frames = listOf(Vec3.X, -Vec3.X).map { Frame(it - Vec3.Z * roll, it, Vec3.Z cross it) }
        val paths = frames.map { PlanarPath.Round(Circle(it, major), -1.0) }
        val seams = listOf(-Vec3.Y, Vec3.Y).map {
            val seam = MitreSeam(paths.first(), paths.last(), frames.first(), roll, it)
            Edge(seam, 0.0, PI / 2, Vertex(seam.point(0.0)), Vertex(seam.point(PI / 2)))
        }
        val uprights = seams.map {
            val line = Line(it.startVertex.position, -Vec3.Z)
            Edge(line, 0.0, depth - roll, it.startVertex, Vertex(line.point(depth - roll)))
        }

        fun arcs(level: Double, size: Double, ends: List<Vertex>) = frames.mapIndexed { i, frame ->
            val axis = frame.copy(origin = frame.x - Vec3.Z * level)
            val limit = acos(-1.0 / size)
            Edge(Circle(axis, size), -limit, limit, ends[i], ends[1 - i])
        }

        val lip = arcs(0.0, major, seams.map { it.endVertex })
        val tube = arcs(roll, radius, seams.map { it.startVertex })
        val exit = arcs(depth, radius, uprights.map { it.endVertex })

        fun walls(i: Int): List<Face> {
            val frame = frames[i]
            val rim = Loop(listOf(Coedge(lip[i], true), Coedge(seams[1 - i], false), Coedge(tube[i], false), Coedge(seams[i], true)))
            val side = listOf(Coedge(tube[i], true), Coedge(uprights[1 - i], true), Coedge(exit[i], false), Coedge(uprights[i], false))
            return listOf(
                Face(Torus(frame, major, roll, 0.0), true, listOf(rim), FaceName("lip$i")),
                Face(Cylinder(frame, radius), false, listOf(Loop(side)), FaceName("bore$i")),
            )
        }

        fun solid(stock: Body = plate()): Body {
            val top = stock.faces.single { it.surface is Plane && it.edges.all { e -> abs(e.midpoint.z) < fit.linear } }
            val base = stock.faces.single { it.surface is Plane && it.edges.all { e -> abs(e.midpoint.z + depth) < fit.linear } }
            val topFace = top.withLoops(top.loops + Loop(lip.map { Coedge(it, false) }))
            val bottom = base.withLoops(base.loops + Loop(exit.map { Coedge(it, true) }))
            val other = stock.faces - top - base
            return Body(other + topFace + bottom + frames.indices.flatMap(::walls))
        }
    }

    private fun rolled(size: Double, blank: Body = plate()): Body {
        val stock = Bores(old).solid(blank)
        assertTrue(BodyCheck.findings(stock).isEmpty())
        val by = (old - size) * (sqrt(2.0) - 1.0)
        val made = Shells.moveFace(stock, picked, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val lips = made.faces.filter { it.forward }.mapNotNull { it.surface as? Torus }
        assertTrue(lips.size >= 2)
        lips.forEach { assertEquals(size, it.minor, fit.linear) }
        return made
    }

    @Test
    fun theEndRecessStopsAtTheWidenedNeighbour() {
        val stock = Bores(old).solid()
        val slot = assertNotNull(stock.faceNamed(picked))
        val rim = radius + old
        val spacing = 2.0
        val half = PI - acos(rim / (2 * spacing))
        for (size in listOf(10, 1000)) {
            val others = List(size) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var reads = 0
            val recess = BoreRecess(spacing - radius, fit) { group.facesOn(it).also { reads++ } }
            val cut = assertNotNull(recess.cut(slot, "recess") { stock })
            assertEquals(4, reads)
            assertTrue(BodyCheck.findings(cut).isEmpty())
            val outer = cut.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - rim) <= fit.linear } == true }
            assertNear(2 * half * rim * old, outer.area())
        }
    }

    @Test
    fun aCoveredRecessNeedsNoHollow() {
        val stock = Bores(old).solid()
        val slot = assertNotNull(stock.faceNamed(picked))
        val recess = BoreRecess(depth, fit, stock::facesOn)
        assertNull(recess.cut(slot, "hidden") { error("the other wall already covers the lip") })
    }

    @Test
    fun bothNeighboursLimitTheRecessInsideTheRow() {
        val spacing = 2.0
        val rim = radius + old
        fun arc(r: Double): Edge {
            val angle = PI / 2 - acos(spacing / (2 * r))
            val curve = Circle(Frame.WORLD, r)
            return Edge(curve, -angle, angle, Vertex(curve.point(-angle)), Vertex(curve.point(angle)))
        }
        val centres = listOf(Vec2(0.0, spacing), Vec2(0.0, -spacing))
        val strip = BoreStrip(radius, rim, spacing - radius, fit)
        val profile = assertNotNull(strip.profile(centres, arc(radius), arc(rim)))
        val tool = Solids.extrude(profile, Frame.WORLD, old, "recess").orThrow()
        assertTrue(BodyCheck.findings(tool).isEmpty())
        val outer = tool.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - rim) <= fit.linear } == true }
        val half = PI / 2 - acos(rim / (2 * spacing))
        assertNear(2 * half * rim * old, outer.area())
        assertNull(BoreStrip(radius, rim, depth, fit).profile(centres, arc(radius), arc(rim)))
    }

    @Test
    fun bothBoreLipsGrowAcrossTheSeams() {
        val size = 1.0
        val expected = Bores(size).solid()
        val made = rolled(size)
        assertEquals(MassProperties.of(expected).volume, MassProperties.of(made).volume, fit.linear)
        assertEquals(2, made.edges.count { it.curve is MitreSeam })
    }

    @Test
    fun theBallRollsOntoTheCoveAndSeparatesTheShelf() {
        val size = 1.52
        val made = rolled(size)
        val bends = made.faces.mapNotNull { it.surface as? Pipe }
        assertEquals(2, bends.size)
        assertEquals(2, made.faces.count { it.surface is Plane && it.edges.all { e -> abs(e.midpoint.z) < fit.linear } })
        val offset = radius + size - distance
        val height = cove - sqrt((size + cove) * (size + cove) - offset * offset)
        bends.forEach {
            assertEquals(size, it.radius, fit.linear)
            val x = (it.reference as Cylinder).frame.origin.x
            val center = it.spine.point(it.spine.parameter(Vec3(x, radius + size, height)))
            assertEquals(height, center.z, fit.linear)
        }
    }

    @Test
    fun aRoundedCornerCarriesTheRollThroughTheTurn() {
        val size = 1.52
        val made = rolled(size, pocket())
        val offset = radius + size - distance
        val sum = size + cove
        val height = cove - sqrt(sum * sum - offset * offset)
        val rings = made.faces.filter { it.forward }.mapNotNull { it.surface as? Torus }
        val lowered = rings.single { it.frame.origin.z > -size + fit.linear }
        assertEquals(height, lowered.frame.origin.z, fit.linear)
        assertEquals(3, made.faces.count { it.surface is Pipe })
    }

    @Test
    fun theCoveSearchStaysWithTheLips() {
        val stock = Bores(old).solid()
        val round = assertNotNull(Rounds.roundOf(stock, picked))

        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val row = BoreRow(group, 1.52, fit) { bounds, margin ->
                group.edgesMeeting(bounds, margin).also { read += it.size }
            }
            val made = assertNotNull(row.grown(round))
            val untouched = others.last().faces.last()
            assertTrue(made.faceNamed(untouched.name) === untouched)
            assertEquals(2, made.faces.count { it.surface is Pipe })
            return read
        }

        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }

    @Test
    fun aLipGrowingPastTheBackDoesNotTurnTheBoreInsideOut() {
        val stock = Bores(old).solid()
        val round = assertNotNull(Rounds.roundOf(stock, picked))
        assertNull(BoreRow(stock, depth + old, fit).grown(round))
    }
}
