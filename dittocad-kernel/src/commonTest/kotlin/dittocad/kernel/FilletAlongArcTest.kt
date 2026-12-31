package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.EdgeChainsWork
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletAlongArcTest {
    private val floor = FaceName("F4.F2.bottom")
    private val top = FaceName("F2.top")

    private fun openTray(): Body {
        val stock = box(90.0, 30.0, 20.0, Vec3.ZERO, "F2")
        val drop = 4.000012921
        val shifted = Shells.shiftFace(stock, top, -Vec3.Z * drop).orThrow()
        val axis = Line(Vec3(0.0, 0.0, 20.0 - drop), Vec3.X)
        val sloped = Shells.turnFace(shifted, top, axis, -PI / 12).orThrow()
        val back = checkNotNull(sloped.faceCalled(FaceName("F2.side2")))
        val uprights = back.edges.filter { (it.startVertex.position.z == 0.0) != (it.endVertex.position.z == 0.0) }
        val rounded = Blends.fillet(sloped, uprights, 12.0, "F3").orThrow()
        val shell = Shells.shell(rounded, 3.5, setOf(top), "F4").orThrow()
        val hinge = Line(Vec3(0.0, 26.5, 3.5), -Vec3.X)
        val tilted = Shells.turnFace(shell, floor, hinge, PI / 18).orThrow()
        val foot = Blends.edgesBetween(tilted, floor, FaceName("F4.F2.side0"))
        return Blends.filletMade(tilted, foot, 16.0, "F5").orThrow()
    }

    private fun tray(): Body {
        val curved = openTray()
        val rim = checkNotNull(curved.faceCalled(top)).edges.filter { edge ->
            curved.facesOn(edge).none { it.name == FaceName("F2.side0") }
        }
        return Blends.filletMade(curved, rim, 0.4, "F8").orThrow()
    }

    @Test
    fun aStoppedSplineStillLeadsAroundTheRim() {
        val body = openTray()
        val edges = alongFloor(body)
        assertEquals(7, edges.size)
        val rounded = Blends.filletMade(body, edges, 6.5, "F7").orThrow()
        val face = checkNotNull(rounded.faceCalled(top))
        val rim = face.edges.filter { edge -> rounded.facesOn(edge).none { it.name == FaceName("F2.side0") } }
        val splines = rim.filter { it.curve is BSplineCurve }
        assertEquals(2, splines.size)
        val inside = face.loops.single { loop -> loop.coedges.any { it.edge in splines } }.coedges.map { it.edge }.toSet()
        assertEquals(10, inside.size)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 + it * 2.0), "box$it").faces }
            val stock = Body(rounded.faces + others)
            val before = EdgeChainsWork.edgesVisited
            splines.forEach { start ->
                val chain = EdgeChains.chainOf(stock, start, face)
                assertEquals(inside, chain.toSet())
                assertEquals(inside.size, chain.size)
            }
            EdgeChainsWork.edgesVisited - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
        when (val rolled = Blends.filletMade(rounded, rim, 0.4, "F8")) {
            is Outcome.Done -> assertTrue(BodyCheck.findings(rolled.value).isEmpty())
            is Outcome.Failed -> assertTrue(rolled.failure.faces.isNotEmpty())
        }
    }

    private fun alongFloor(body: Body): List<Edge> {
        val flat = checkNotNull(body.faceCalled(floor))
        val slope = checkNotNull(body.faceCalled(FaceName("F5[F4.F2.bottom|F4.F2.side0]")))
        val lip = body.faceCalled(FaceName("F8[F2.top|${slope.name.value}]"))
        return listOfNotNull(flat, slope, lip).flatMap { face ->
            face.edges.filter { edge ->
                body.facesOn(edge).none { it !== face && (it === flat || it === slope || it === lip || it.name == top) }
            }
        }
    }

    @Test
    fun aRoundMeetsTheRolledRimOnItsOwnArc() {
        val body = tray()
        val edges = alongFloor(body)
        assertEquals(11, edges.size)
        val made = Blends.filletMade(body, edges, 2.0, "F9").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(made.properties.volume > body.properties.volume)
        val shifted = made.transformed(Transform.translation(Vec3(90.0, -30.0, 20.0)))
        assertEquals(made.properties.volume, shifted.properties.volume, Tolerance.DEFAULT.linear)
        assertTrue(BodyCheck.findings(shifted).isEmpty())
    }

    @Test
    fun distantBoxesDoNotAddCornerWork() {
        val base = tray()
        val edges = alongFloor(base)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 + it * 2.0), "box$it").faces }
            val stock = Body(base.faces + others)
            val before = BlendWork.turns
            Blends.filletMade(stock, edges, 2.0, "F9").orThrow()
            BlendWork.turns - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
