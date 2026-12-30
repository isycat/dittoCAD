package dittocad.kernel

import dittocad.kernel.construct.CornerSplits
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Swept
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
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
import dittocad.kernel.topology.facesSince
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ResurfacingAndRoundReadingTest {
    @Test
    fun multiLoopPipeFilletIsRecognizedAsRound() {
        val radius = 0.8
        val spine = Circle(Frame.WORLD, 5.0)
        val pipe = Pipe(spine, radius, Plane(Frame.WORLD), 0.0)
        val top = Circle(Frame(Vec3(0.0, 0.0, radius), Vec3.X, Vec3.Y), 5.0)
        val bottom = Circle(Frame(Vec3(0.0, 0.0, -radius), Vec3.X, Vec3.Y), 5.0)
        val topVertex = Vertex(top.point(0.0))
        val topEdge = Edge(top, 0.0, 2.0 * PI, topVertex, topVertex)
        val b0 = Vertex(bottom.point(0.0))
        val b1 = Vertex(bottom.point(PI))
        val botFirst = Edge(bottom, 0.0, PI, b0, b1)
        val botSecond = Edge(bottom, PI, 2.0 * PI, b1, b0)
        val face = Face(
            pipe,
            forward = false,
            loops = listOf(
                Loop(listOf(Coedge(topEdge, true))),
                Loop(listOf(Coedge(botFirst, false), Coedge(botSecond, false))),
            ),
            name = FaceName("pipeRound"),
        )

        val swept = Swept.of(face)
        assertNotNull(swept, "a multi-loop constant-radius pipe is read as a swept round")
        assertNear(radius, swept.radius, 1e-9, "pipe radius")
        assertTrue(!swept.convex, "inward pipe is concave")
    }

    @Test
    fun smoothAlongReadsInteriorBendPastBSplineBoundary() {
        val radius = 0.25
        val weight = sqrt(0.5)
        val spline = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(
                listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 10.0)),
                listOf(Vec3(radius, 0.0, 0.0), Vec3(radius, 0.0, 10.0)),
                listOf(Vec3(radius, radius, 0.0), Vec3(radius, radius, 10.0)),
            ),
            listOf(listOf(1.0, 1.0), listOf(weight, weight), listOf(1.0, 1.0)),
        )
        val v0 = Vertex(Vec3(-4e-5, 0.0, 0.0))
        val v1 = Vertex(Vec3(-4e-5, 0.0, 10.0))
        val edge = Edge(Line(v0.position, Vec3.Z), 0.0, 10.0, v0, v1)
        val loop = listOf(Loop(listOf(Coedge(edge, true))))
        val fillet = Face(spline, forward = true, loops = loop, name = FaceName("fillet"))
        // Tilt the plane by 0.05 rad and offset the edge 4e-5 mm past the patch side; flat run-on would fail smoothAlong.
        val tilt = 0.05
        val plane = Face(
            Plane(Frame(Vec3.ZERO, Vec3(cos(tilt), sin(tilt), 0.0), Vec3.Z)),
            forward = true,
            loops = loop,
            name = FaceName("wall"),
        )

        assertTrue(
            smoothAlong(edge, fillet, plane, Tolerance.DEFAULT),
            "boundary curvature is measured inside the B-spline patch rather than on its flat run-on",
        )
    }

    @Test
    fun resurfacingStopsPromptlyWhenAmbientWorkIsDropped() {
        val block = box(10.0, 10.0, 10.0, name = "block")
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                Resurfacing(block, OffsetMove({ -1.0 }, Tolerance.DEFAULT, closing = true), Tolerance.DEFAULT).result()
            }
        }
    }

    @Test
    fun cornerSplitPrefersSidedWayOverOnwardOnSmoothSeam() {
        val c = Vertex(Vec3(0.0, 0.0, 0.0))
        val vAb = Vertex(Vec3(1.0, 0.0, 0.0))
        val vBc = Vertex(Vec3(0.0, 1.0, 0.0))
        val vCd = Vertex(Vec3(-1.0, 0.0, 0.0))
        val vDa = Vertex(Vec3(0.0, -1.0, 0.0))
        val vOut1 = Vertex(Vec3(1.0, -1.0, 0.0))
        val vOut2 = Vertex(Vec3(1.0, 1.0, 0.0))
        val vOut3 = Vertex(Vec3(-1.0, 1.0, 0.0))
        val vOut4 = Vertex(Vec3(-1.0, -1.0, 0.0))

        fun seg(a: Vertex, b: Vertex): Edge =
            Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)

        fun quad(surface: Plane, name: String, vararg coedges: Coedge): Face =
            Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

        val eAb = seg(c, vAb)
        val eBc = seg(c, vBc)
        val eCd = seg(c, vCd)
        val eDa = seg(c, vDa)
        val o1 = seg(vAb, vOut1)
        val o2 = seg(vOut1, vDa)
        val o3 = seg(vBc, vOut2)
        val o4 = seg(vOut2, vAb)
        val o5 = seg(vCd, vOut3)
        val o6 = seg(vOut3, vBc)
        val o7 = seg(vDa, vOut4)
        val o8 = seg(vOut4, vCd)

        val flat = Plane(Frame.WORLD)
        val tiltedC = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, -0.5, 1.0).normalized()))
        val tiltedD = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 0.5, 1.0).normalized()))
        val fA = quad(flat, "A", Coedge(eAb, true), Coedge(o1, true), Coedge(o2, true), Coedge(eDa, false))
        val fB = quad(flat, "B", Coedge(eBc, true), Coedge(o3, true), Coedge(o4, true), Coedge(eAb, false))
        val fC = quad(tiltedC, "C", Coedge(eCd, true), Coedge(o5, true), Coedge(o6, true), Coedge(eBc, false))
        val fD = quad(tiltedD, "D", Coedge(eDa, true), Coedge(o7, true), Coedge(o8, true), Coedge(eCd, false))
        val local = listOf(fA, fB, fC, fD)
        fun split(body: Body) = CornerSplits(
            body,
            listOf(c),
            placed = { _, three, _ ->
                val names = three.map { it.name.value }.toSet()
                when (names) {
                    setOf("A", "B", "C") -> Vec3(0.2, 0.0, 0.0) to true
                    setOf("C", "D", "A") -> Vec3(-1.5, -0.2, 0.0) to true
                    setOf("B", "C", "D") -> Vec3(0.0, -0.2, 0.0) to true
                    setOf("D", "A", "B") -> Vec3(0.2, 0.0, 0.0) to true
                    else -> null
                }
            },
            Tolerance.DEFAULT,
        )
        for (size in listOf(10, 1_000)) {
            val boxes = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3(it * 2.0 + 5.0, 0.0, 0.0), "box$it").faces }
            val body = Body(local + boxes)
            val split = split(body)
            val before = MoveWork.surfacesRead
            val after = split.result()
            assertEquals(local.size.toLong(), MoveWork.surfacesRead - before)
            assertEquals(local.map { it.name }, after.facesSince(body).map { it.name })
            val made = split.made.single()
            assertEquals(setOf("A", "C"), after.facesOn(made).map { it.name.value }.toSet())
        }
    }
}
