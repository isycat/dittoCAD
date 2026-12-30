package dittocad.kernel

import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.SplineEnd
import dittocad.kernel.blend.cutterFolds
import dittocad.kernel.blend.endsAtBothRims
import dittocad.kernel.blend.foldsCutter
import dittocad.kernel.blend.segment
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.TrieWork
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplineEndTest {
    private val fit = Tolerance.DEFAULT
    private val label = FaceName("round[x|y]")
    private val size = Vec3(4.0, 4.0, 12.0)

    // The column splits at z = 4. One side of the cutter folds onto the upper wall as far as z = 6.
    private inner class Column(unrelated: Int) {
        private val lines = mutableMapOf<Set<Vertex>, Edge>()
        private val linear = listOf(0.0, 0.0, 1.0, 1.0)
        private val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        private val weights = listOf(1.0, sqrt(0.5), 1.0)
        private fun point(x: Int, y: Int, z: Int) = Vertex(Vec3(x.toDouble(), y.toDouble(), z.toDouble()))

        private inner class Row(z: Int) {
            val c = point(0, 0, z)
            val d = point(4, 0, z)
            val f = point(4, 4, z)
            val e = point(0, 4, z)
            val a = point(1, 0, z)
            val b = point(0, 1, z)
            val arc = listOf(b.position, c.position, a.position)

            fun quarter() {
                val curve = BSplineCurve(2, quadratic, arc, weights)
                lines[setOf(a, b)] = Edge(curve, 0.0, 1.0, b, a)
            }
        }

        private val base = Row(0)
        private val rim = Row(4)
        private val cap = Row(6)
        private val top = Row(12)
        private val x = Plane(Frame.fromZ(Vec3.ZERO, -Vec3.X))
        private val y = Plane(Frame.fromZ(Vec3.ZERO, -Vec3.Y))
        private val down = Plane(Frame.fromZ(Vec3.ZERO, -Vec3.Z))
        private val surface = BSplineSurface(
            1,
            1,
            linear,
            linear,
            listOf(listOf(base.c.position, rim.c.position), listOf(base.d.position, rim.d.position)),
        )

        private fun wall(name: String, surface: Surface, vararg row: Vertex): Face {
            val uses = (row.toList() + row.first()).zipWithNext { a, b ->
                val edge = lines.getOrPut(setOf(a, b)) { segment(a, b) }
                Coedge(edge, edge.startVertex === a)
            }
            return Face(surface, true, listOf(Loop(uses)), FaceName(name))
        }

        private val front = wall("y", surface, base.c, base.d, rim.d, rim.c)
        private val left = wall("x", x, base.e, base.c, rim.c, rim.e)
        private val upper = wall("upper", y, rim.c, rim.d, top.d, top.c)
        private val back = wall("back", x, rim.e, rim.c, top.c, top.e)
        private val bottom = wall("bottom", down, base.c, base.e, base.f, base.d)
        val edge = lines.getValue(setOf(base.c, rim.c))
        val high = rim.c to "high"
        val low = base.c to "low"
        val rolling = listOf(left, Face(surface.runOnPastBorders(1.0, fit), true, front.loops, front.name))

        private fun rest(): List<Face> {
            val right = Plane(Frame.fromZ(base.d.position, Vec3.X))
            val rear = Plane(Frame.fromZ(base.e.position, Vec3.Y))
            val lid = Plane(Frame.fromZ(top.c.position, Vec3.Z))
            return listOf(
                wall("right", right, base.d, base.f, top.f, top.d, rim.d),
                wall("rear", rear, base.f, base.e, rim.e, top.e, top.f),
                wall("lid", lid, top.c, top.d, top.f, top.e),
            )
        }

        private val others = (1..unrelated).flatMap { i ->
            val frame = Frame(Vec3.X * (10.0 * i), Vec3.X, Vec3.Y)
            Solids.box(size, "box$i", frame).orThrow().faces
        }

        val stock = Body(listOf(front, left, upper, back, bottom) + rest() + others)

        private fun tool(): List<Face> {
            val pipe = BSplineSurface(
                2,
                1,
                quadratic,
                linear,
                base.arc.zip(cap.arc) { a, b -> listOf(a, b) },
                weights.map { listOf(it, it) },
            )
            val side = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
            val end = Plane(Frame.fromZ(cap.c.position, -Vec3.Z))
            return listOf(
                wall(label.value, pipe, base.b, base.a, rim.a, cap.a, cap.b, rim.b),
                wall("round.first", side, rim.c, rim.b, cap.b, cap.c),
                wall("round.high", end, cap.b, cap.a, cap.c),
            )
        }

        fun folded(): Body {
            base.quarter()
            cap.quarter()
            val changes = mapOf(
                front to wall("y", surface, base.a, base.d, rim.d, rim.a),
                left to wall("x", x, base.e, base.b, rim.b, rim.e),
                upper to wall("upper", y, rim.a, rim.d, top.d, top.c, cap.c, cap.a),
                back to wall("back", x, rim.e, rim.b, rim.c, cap.c, top.c, top.e),
                bottom to wall("bottom", down, base.b, base.e, base.f, base.d, base.a),
            )
            return carriedBody(stock, changes.mapValues { listOf(it.value) }, tool())
        }
    }

    @Test
    fun onlyAContinuationAtBothStraightSeamsCanCloseTheFold() {
        val c = Column(0)
        val raw = c.folded()
        val end = SplineEnd(c.stock, raw, c.edge, "round", label, fit)
        assertTrue(raw.foldsCutter(c.stock, "round"))
        assertNull(end.trimmed(c.rolling, listOf(c.low)))
        assertNull(end.trimmed(c.stock.facesOn(c.edge), listOf(c.high)))
        val copies = c.rolling.map { Face(it.surface, it.forward, it.loops.toMutableList(), it.name, it.origins) }
        assertNull(end.trimmed(copies, listOf(c.high)))
    }

    @Test
    fun closingStartsAtAnyVertexOfTheSameCapAndKeepsBothContacts() {
        val c = Column(0)
        val raw = c.folded()
        val capName = FaceName("round.high")
        assertFalse(assertNotNull(raw.faceCalled(capName)).endsAtBothRims(c.stock, raw, c.edge, fit))
        val end = SplineEnd(c.stock, raw, c.edge, "round", label, fit)
        val done = assertNotNull(end.trimmed(c.rolling, listOf(c.high)))
        val cap = assertNotNull(done.faceCalled(capName))
        val uses = cap.loops.single().coedges
        uses.indices.forEach { first ->
            val start = cap.withLoops(listOf(Loop(uses.drop(first) + uses.take(first))))
            val turned = done.withFaces(mapOf(cap to listOf(start)))
            val cleaned = MadeUpEnds(c.stock, listOf(c.edge), 1.0, "round", fit).cleaned(Outcome.Done(turned)).orThrow()
            assertTrue(cleaned.faceCalled(capName) === start)
            assertTrue(BodyCheck.wholeSince(cleaned, listOf(c.stock), fit))
            assertEquals(PI - 4.0, cleaned.properties.volume - c.stock.properties.volume, fit.linear)
        }
    }

    @Test
    fun aFoldedExtensionStopsAtBothContactsAndKeepsTheWholeQuarterRound() {
        fun measured(unrelated: Int): List<Long> {
            val c = Column(unrelated)
            val uses = c.stock.usesOf.getValue(c.edge)
            assertEquals(c.stock.facesOn(c.edge), uses.map { it.first })
            assertEquals(2, uses.size)
            val raw = c.folded()
            // The Boolean checks both uses of each cut edge before it passes the folded cut to the fillet.
            val folds = raw.cutterFolds(c.stock, "round")
            assertTrue(folds.isNotEmpty())
            folds.forEach { edge ->
                val pair = raw.usesOf.getValue(edge)
                assertEquals(2, pair.size)
                assertTrue(pair.first().second.forward != pair.last().second.forward)
            }
            val end = SplineEnd(c.stock, raw, c.edge, "round", label, fit)
            val before = listOf(TracingWork.followed, TracingWork.cells, Booleans.runs, FaceReads.faces, TrieWork.entries)
            val done = assertNotNull(end.trimmed(c.rolling, listOf(c.high)))
            val cleaning = MadeUpEnds(c.stock, listOf(c.edge), 1.0, "round", fit)
            assertTrue(cleaning.off(done) === done)
            val after = listOf(TracingWork.followed, TracingWork.cells, Booleans.runs, FaceReads.faces, TrieWork.entries)
            val work = after.zip(before) { a, b -> a - b }
            assertTrue(work.first() > 0)
            assertFalse(done.foldsCutter(c.stock, "round"))
            assertTrue(BodyCheck.wholeSince(done, listOf(c.stock), fit))
            assertNull(done.faceCalled(FaceName("round.first")))
            val cap = assertNotNull(done.faceCalled(FaceName("round.high")))
            assertEquals(3, cap.edges.size)
            assertTrue(cap.edges.all { kotlin.math.abs(it.midpoint.z - 4.0) <= fit.linear })
            assertEquals(PI - 4.0, done.properties.volume - c.stock.properties.volume, fit.linear)
            return work
        }
        assertEquals(measured(10), measured(1_000))
    }
}
