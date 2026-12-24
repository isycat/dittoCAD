package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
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
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Balls a little wider than the groove they lie in part it, and each leaves a short edge on the bore either side of it. */
class FilletBesideABallInItsRaceTest {
    private val major = 6.0
    private val bore = 7.0
    private val radius = 0.5

    /** A ring grooved by [tube] on the side that faces the balls, from [near] to [far] of its axis. */
    private fun ring(tube: Double, near: Double, far: Double): Body {
        val depth = sqrt(tube * tube - (near - major) * (near - major))
        val start = Vec2(near, -2.0)
        val parts = listOf(
            Segment.LineTo(Vec2(near, -depth)),
            Segment.ArcTo(Vec2(near, depth), Vec2(major, 0.0), counterclockwise = far > near),
            Segment.LineTo(Vec2(near, 2.0)),
            Segment.LineTo(Vec2(far, 2.0)),
            Segment.LineTo(Vec2(far, -2.0)),
            Segment.LineTo(start),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        return Solids.revolve(Profile(ProfileLoop.Path(start, parts)), upright, axis, 2.0 * PI, "ring$far").orThrow()
    }

    private fun race(tube: Double, sphere: Double): Body {
        val balls = listOf(Vec3.Y, -Vec3.Y).mapIndexed { k, way ->
            Body(listOf(Face(Sphere(Frame(way * major, Vec3.Z, Vec3.X), sphere), true, emptyList(), FaceName("ball$k"))))
        }
        return (balls + ring(tube, 5.0, 4.0)).fold(ring(tube, bore, 8.0)) { held, next -> Booleans.union(held, next).orThrow() }
    }

    private fun Body.besideTheGroove(): Edge = edges.first { edge ->
        facesOn(edge).let { on -> on.any { it.surface is Sphere } && on.any { it.surface is Cylinder } }
    }

    /** This with [edge] written as a file writes it: an ellipse, here the bore's in the plane through its ends and middle. */
    private fun Body.asFiled(edge: Edge): Body {
        val (from, to, top) = listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint)
        val rise = top - (from + to) * 0.5
        val centre = top - rise * (top.y / rise.y)
        val half = asin(from.distanceTo(to) / 2.0 / bore)
        val ellipse = Ellipse(Frame(centre, (centre - top).normalized(), (from - to).normalized()), top.distanceTo(centre), bore)
        val filed = Edge(ellipse, PI - half, PI + half, edge.startVertex, edge.endVertex)
        val swapped = { use: Coedge -> if (use.edge === edge) Coedge(filed, use.forward) else use }
        return Body(faces.map { face -> Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(swapped)) }, face.name) })
    }

    private fun fill(body: Body, picked: Edge, volume: Double, covered: Double) {
        val bored = body.facesOn(picked).single { it.surface is Cylinder }
        val goneOn = assertNotNull(CarriedCut.goneOn(body, picked, Section.Round(radius), "fillet", Tolerance.DEFAULT))
        val asked = Blends.filletMade(body, listOf(picked), radius, "fillet").orThrow()
        listOf(goneOn, asked).forEach { made -> check(body, bored, made, volume, covered) }
    }

    private fun check(body: Body, bored: Face, made: Body, volume: Double, covered: Double) {
        assertEquals(body.faces.size + 1, made.faces.size)
        val round = made.faces.single { it.surface is Pipe }
        assertEquals(1, round.edges.count { edge -> made.facesOn(edge).any { it.surface is Sphere } })
        assertEquals(2, round.edges.count { edge -> made.facesOn(edge).any { it.surface is Torus } })
        assertNear(covered, bored.area() - made.faces.single { it.name == bored.name }.area(), 1e-6)
        assertNear(volume, checkedProperties(made).volume - checkedProperties(body).volume, 1e-5)
    }

    @Test
    fun theRoundRunsOnToTheGrooveOnThePickedSideAlone() {
        // Gauss's rule over r dr dp: the width along the axis between the groove or the sphere and the ball rolled on sphere and bore.
        val part = race(1.25, 1.26)
        fill(part, part.besideTheGroove(), 0.2418067, 2.272791957)
    }

    @Test
    fun anEdgeFiledAsAnEllipseIsFollowedWhereItsFacesMeet() {
        val part = race(1.28354976529934, 1.284)
        val filed = part.asFiled(part.besideTheGroove())
        fill(filed, filed.edges.single { it.curve is Ellipse }, 0.2281383, 2.195572554)
    }
}
