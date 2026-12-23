package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.OpeningCorners
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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
    fun aShortShaftEndsBeforeTheOffsetCrossing() {
        val part = ring(1.0, PI, 7.4)
        val bevel = part.faces.single { it.surface is Cone }
        assertNull(TaperedRims(emptySet(), fit, part::facesOn).section(bevel, t))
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
