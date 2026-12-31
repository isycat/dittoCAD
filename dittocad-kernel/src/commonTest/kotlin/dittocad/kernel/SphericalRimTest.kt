package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SteppedPlane
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SphericalRimTest {
    private val fit = Tolerance.DEFAULT

    private fun socket(): Body {
        val zero = Vec2(0.0, 0.0)
        val start = Vec2(5.0, 0.0)
        val centre = Vec2(sqrt(6.0), 2.5)
        val path = listOf(
            Segment.ArcTo(Vec2(4.0, 3.0), zero, true),
            Segment.LineTo(Vec2(centre.x, 3.0)),
            Segment.ArcTo(centre * (3.0 / 3.5), centre, true),
            Segment.ArcTo(Vec2(3.0, 0.0), zero, false),
            Segment.LineTo(start),
        )
        val cup = Solids.revolve(
            Profile(ProfileLoop.Path(start, path)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(zero, Vec2(0.0, 1.0)),
            2 * PI,
            "cup",
        ).orThrow()
        val frame = Frame.WORLD.copy(origin = Vec3(3.5, -6.0, -1.0))
        val tool = Solids.box(Vec3(3.0, 12.0, 7.0), "flat", frame).orThrow()
        return Booleans.subtract(cup, tool, fit).orThrow()
    }

    private fun cap(body: Body) = body.faces.single { it.surface is Plane && it.loops.size == 2 && it.edges.first().midpoint.z > 0.0 }

    private fun split(part: Body, edge: Edge): Body {
        val span = edge.end - edge.start
        val lo = edge.start + span / 10
        val hi = edge.end - span / 10
        val a = Vertex(edge.curve.point(lo))
        val b = Vertex(edge.curve.point(hi))
        fun shoulder(p: Vertex, q: Vertex): Coedge {
            val path = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(p.position, q.position))
            return Coedge(Edge(path, 0.0, 1.0, p, q), true)
        }
        val front = Coedge(Edge(edge.curve, lo, hi, a, b), true)
        val chain = Loop(listOf(shoulder(edge.startVertex, a), front, shoulder(b, edge.endVertex)))
        return Body(
            part.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                when {
                                    use.edge !== edge -> listOf(use)
                                    use.forward -> chain.coedges
                                    else -> chain.reversed().coedges
                                }
                            },
                        )
                    },
                )
            },
        )
    }

    private fun contacts(body: Body, rim: Face, pose: Transform = Transform.IDENTITY) {
        val adjacent = body.facesBeside(rim)
        val outside = adjacent.single { it.surface is Sphere }
        val circle = outside.edges.single { rim in body.facesOn(it) }.curve as Circle
        assertTrue(pose.point(Vec3.Z * 3.25).distanceTo(circle.frame.origin) <= fit.linear)
        val front = adjacent.single { it.surface is Plane }
        val line = front.edges.single { rim in body.facesOn(it) }
        assertTrue(pose.point(Vec3(3.5, 0.0, 3.25)).distanceTo(line.midpoint) <= fit.linear)
        assertEquals(sqrt(25.0 - 3.25 * 3.25), circle.radius, fit.linear)
        val round = adjacent.single { it.surface is Torus }
        val ring = round.surface as Torus
        assertEquals(0.5, ring.minor, fit.linear)
        assertEquals(sqrt(3.5 * 3.5 - 2.75 * 2.75), ring.major, fit.linear)
        for (edge in round.edges) {
            val other = body.facesOn(edge).single { it !== round }
            assertTrue(smoothAlong(edge, round, other, fit))
        }
    }

    @Test
    fun shouldersEndOnTheSphereBeforeTheNewRimInAnyPose() {
        val plain = socket()
        val end = cap(plain)
        val part = split(plain, end.edges.single { it.curve is Line })
        val pose = Transform.rotation(Vec3(1.0, 2.0, 3.0), 0.7, Vec3(1.0, -2.0, 3.0))
        val stock = part.transformed(pose)
        val rim = assertNotNull(stock.faceCalled(end.name))
        val made = assertNotNull(SteppedPlane(stock, rim, fit).carried(pose.direction(Vec3.Z * 0.25)))
        assertEquals(emptyList(), BodyCheck.findings(made, fit))
        contacts(made, assertNotNull(made.faceCalled(end.name)), pose)
        val reference = assertNotNull(SteppedPlane(plain, end, fit).carried(Vec3.Z * 0.25))
        assertEquals(reference.properties.volume, made.properties.volume, fit.linear)
    }

    @Test
    fun aStepOnTheFlatKeepsTheSphereAndRollsTheInnerRim() {
        val part = socket()
        val cap = cap(part)
        fun count(extra: Int): Int {
            val far = (1..extra).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val stock = Body(part.faces + far)
            var seen = 0
            val change = SteppedPlane(stock, cap, fit) { stock.facesOn(it).also { walls -> seen += walls.size } }
            val made = assertNotNull(change.carried(Vec3.Z * 0.25))
            assertSame(far.last(), made.faceCalled(far.last().name))
            assertTrue(BodyCheck.soundSince(made, listOf(stock), fit))
            contacts(made, assertNotNull(made.faceCalled(cap.name)))
            return seen
        }
        val small = count(10)
        assertTrue(small > 0)
        assertEquals(small, count(1_000))
    }
}
