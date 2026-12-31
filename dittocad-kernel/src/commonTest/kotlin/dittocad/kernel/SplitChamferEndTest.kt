package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitChamferEndTest {
    private fun bracket(): Body {
        val section = ProfileLoop.Path(
            Vec2(0.0, 2.0),
            listOf(
                Segment.ArcTo(Vec2(0.0, -2.0), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(6.0, -2.0)),
                Segment.LineTo(Vec2(6.0, 2.0)),
                Segment.LineTo(Vec2(0.0, 2.0)),
            ),
        )
        val stock = box(10.0, 10.0, 5.25, Vec3(-5.0, -5.0, -0.25), "stock")
        val end = Frame(Vec3(-6.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val slot = Solids.extrude(Profile(section), end, 12.0, "slot").orThrow()
        val upright = Solids.cylinder(1.5, 6.0, "upright", Frame(Vec3(0.0, -0.262, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val across = Solids.cylinder(1.5, 6.0, "across", Frame(Vec3(0.01, -6.0, -0.5), Vec3.X, -Vec3.Z)).orThrow()
        return listOf(slot, upright, across).fold(stock) { solid, tool -> Booleans.subtract(solid, tool).orThrow() }
    }

    private fun picked(body: Body) = body.edges.single { edge ->
        val sides = body.facesOn(edge)
        edge.midpoint.x < 0 && sides.all { it.surface is Cylinder } &&
            sides.any { it.name.value.startsWith("slot.") } && sides.any { it.name.value.startsWith("upright.") }
    }

    @Test
    fun aBoreCutsOnlyPartOfTheLastSection() {
        val stock = bracket()
        val edge = picked(stock)
        val made = Blends.chamfer(stock, listOf(edge), 0.2, "cut").orThrow()
        // The integral of z times the outward normal's z component over the changed patches.
        assertEquals(0.055893694, stock.properties.volume - made.properties.volume, Tolerance.DEFAULT.linear)
        val cap = made.faces.single { it.surface is Plane && stock.faceCalled(it.name) == null }
        val span = cap.edges.single { line -> made.facesOn(line).any { it.surface is Ruled } }
        val band = made.facesOn(span).single { it.surface is Ruled }
        val trimmed = band.edges.single { it.curve is SectionAcross }
        assertTrue(made.facesOn(trimmed).any { it.name.value.startsWith("across.") })
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    private fun splineBracket(): Body {
        val stock = bracket()
        val edge = picked(stock)
        val curve = edge.curve.asSpline(edge.start, edge.end, 1e-6)
        val rail = Edge(curve, edge.start, edge.end, edge.startVertex, edge.endVertex)
        return Body(
            stock.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { if (it.edge === edge) it.copy(edge = rail) else it })
                    },
                )
            },
        )
    }

    @Test
    fun aContactTurningBackAtTheBoreEndsBeforeTheFold() {
        val raw = splineBracket()
        val edge = picked(raw)
        val placements = listOf(Transform.IDENTITY, Transform.reflection(Vec3.ZERO, Vec3.X), Transform.translation(Vec3(50.0, -30.0, 20.0)))
        val removed = placements.map { placement ->
            val stock = raw.transformed(placement)
            val pick = stock.edges.minBy { it.midpoint.distanceTo(placement.point(edge.midpoint)) }
            val made = Blends.chamfer(stock, listOf(pick), 1.05, "cut").orThrow()
            assertTrue(BodyCheck.findings(made).isEmpty())
            val closure = made.faces.fold(Vec3.ZERO) { sum, face -> sum + face.measure.facing }
            assertTrue(closure.length < Tolerance.DEFAULT.linear)
            stock.properties.volume - made.properties.volume
        }
        assertTrue(removed.first() > 0.0)
        removed.forEach { assertEquals(removed.first(), it, Tolerance.DEFAULT.linear) }
    }

    @Test
    fun distantBoxesDoNotAddContactSolves() {
        assertLocalSolves(bracket(), 0.2)
        assertLocalSolves(splineBracket(), 1.05)
    }

    private fun assertLocalSolves(base: Body, size: Double) {
        val counts = listOf(10, 1000).map { count ->
            val picked = picked(base)
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val stock = Body(base.faces + others)
            val before = RuledWork.feet
            Blends.chamfer(stock, listOf(picked), size, "cut").orThrow()
            RuledWork.feet - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
