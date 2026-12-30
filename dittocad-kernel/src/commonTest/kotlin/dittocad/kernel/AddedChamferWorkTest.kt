package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AddedChamferWorkTest {
    private fun slopedFoot(): Pair<Body, Edge> {
        val corner = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(4.0, 0.0)),
                Segment.LineTo(Vec2(4.0, 1.0)),
                Segment.LineTo(Vec2(2.0, 1.0)),
                Segment.ArcTo(Vec2(1.0, 2.0), Vec2(2.0, 2.0), false),
                Segment.LineTo(Vec2(1.0, 4.0)),
                Segment.LineTo(Vec2(0.0, 4.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val angle = Solids.extrude(Profile(corner), Frame.WORLD, 4.0, "angle").orThrow()
        val section = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 1.5), Vec2(0.0, 2.0)))
        val floor = Solids.extrude(section, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 4.0, "floor").orThrow()
        val stock = Booleans.union(angle, floor).orThrow()
        val foot = stock.edges.single { it.curve is Ellipse }
        val start = foot.startVertex
        val end = foot.endVertex
        val arc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(start.position, Vec3(1.0, 1.0, 1.875), end.position),
            listOf(1.0, sqrt(0.5), 1.0),
        )
        val edge = Edge(arc, 0.0, 1.0, start, end)
        val faces = stock.faces.map { face ->
            if (foot !in face.edges) {
                face
            } else {
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === foot) it.copy(edge = edge) else it }) }
                face.withLoops(loops)
            }
        }
        return Body(faces) to edge
    }

    private fun among(stock: Body, count: Int): Body {
        val others = List(count) { i ->
            val corner = Vec3(10.0 + (i % 10) * 2.0, (i / 10 % 10) / 4.0, (i / 100) / 4.0)
            box(1.0, 0.125, 0.125, corner, "other$i")
        }
        return Body(stock.faces + others.flatMap { it.faces })
    }

    @Test
    fun aChamferAboveASlopingFloorFindsTheAddedMaterialInEachUnion() {
        fun pairs(count: Int): Long {
            val (stock, edge) = slopedFoot()
            val model = among(stock, count)
            val far = model.faces.last()
            val runs = Booleans.runs
            val before = BooleanWork.pairs
            val made = Blends.chamfer(model, listOf(edge), 0.5, "bevel").orThrow()
            val worked = BooleanWork.pairs - before
            assertEquals(19L, Booleans.runs - runs)
            assertTrue(worked > 0L)
            assertSame(far, made.faceCalled(far.name))
            val local = Body(made.faces.filterNot { it.name.value.startsWith("other") })
            assertEquals(13, local.faces.size)
            val bevel = local.faces.map { it.name.value }.filter { it.startsWith("bevel.") }
            assertEquals(listOf("bevel.chamfer.face", "bevel.chamfer.low", "bevel.chamfer.high"), bevel)
            assertEquals(0.1664139208685782, checkedProperties(local).volume - stock.properties.volume, Tolerance.DEFAULT.linear)
            return worked
        }
        assertEquals(pairs(10), pairs(1000))
    }

    @Test
    fun aChamferThatRunsPastAllFourEndsIsRefused() {
        val (stock, edge) = slopedFoot()
        val model = among(stock, 10)
        val runs = Booleans.runs
        val made = Blends.chamfer(model, listOf(edge), 3.5, "bevel")
        val reason = assertIs<Outcome.Failed>(made).failure
        assertEquals(7L, Booleans.runs - runs)
        assertEquals(FailureKind.INVALID_INPUT, reason.kind)
        val ends = listOf(Vec3(1.0, 3.0, 1.625), Vec3(1.0, 2.0, 2.875), Vec3(3.0, 1.0, 1.875), Vec3(2.0, 1.0, 2.9375))
        assertEquals(ends.size, reason.at.size)
        for (end in ends) assertTrue(reason.at.any { it.distanceTo(end) <= Tolerance.DEFAULT.linear })
    }
}
