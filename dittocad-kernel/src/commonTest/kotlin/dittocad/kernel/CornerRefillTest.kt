package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FillRim
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.SmoothFill
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A corner between fillets closed with one smooth face, filled between the faces round it, and filled anew where a fillet there is resized. */
class CornerRefillTest {
    /** A block on a plate, its upright corner rounded and its foot filleted round that, the corner's torus drawn as a filled face, as files have it. */
    private val body: Body = run {
        val plate = box(40.0, 40.0, 4.0, Vec3(-20.0, -20.0, -4.0), "plate")
        val sharp = Booleans.union(plate, box(LONG, LONG, 5.0, Vec3.ZERO, "block")).orThrow()
        val upright = sharp.edges.filter { abs(it.midpoint.x - LONG) < NEAR && abs(it.midpoint.y - LONG) < NEAR }
        val rounded = Blends.fillet(sharp, upright, RADIUS, "upright").orThrow()
        val foot = rounded.edges.filter { edge ->
            val at = edge.midpoint
            abs(at.z) < NEAR && minOf(at.x, at.y) > NEAR && maxOf(at.x, at.y) < LONG + NEAR
        }
        val footed = Blends.fillet(rounded, foot, RADIUS, "foot").orThrow()
        filled(footed, footed.faces.single { it.surface is Torus })
    }

    private fun filled(body: Body, face: Face): Body {
        val surface = assertNotNull(SmoothFill(rims(body, face), Tolerance.DEFAULT.linear).surface)
        val patch = Face(surface, true, face.loops, face.name, face.origins)
        return carriedBody(body, mapOf(face to listOf(patch)), emptyList())
    }

    private fun rims(body: Body, face: Face): List<FillRim> = face.loops.single().coedges.map { use ->
        val beyond = body.facesOn(use.edge).single { it !== face }
        FillRim(use.edge.curve, use.startParameter to use.endParameter, normal = beyond::normalAt)
    }

    /** The fillet along x made half its size alone: the corner is filled anew between it and the next, which keeps its own. */
    @Test
    fun aFilletGetsSmallerAtAFilledCorner() {
        val radius = RADIUS / 2
        val fillet = body.faces.single { it.surface is Cylinder && it.bounds.size.x > LONG / 2 }
        val made = Rounds.resize(body, setOf(fillet.name), radius, alone = true).orThrow()
        assertEquals(emptyList(), BodyCheck.newFindings(made, listOf(body), Tolerance.DEFAULT))
        assertEquals(body.faces.size, made.faces.size)
        assertEquals(1, made.faces.count { it.surface is BSplineSurface })
        assertEquals(radius, (made.facesCalled(fillet.name).single().surface as Cylinder).radius, 1e-9)
        // The straight fillet changes by its section all along; the corner by less than as much along its whole turn.
        val section = (RADIUS * RADIUS - radius * radius) * (1 - PI / 4)
        val gone = body.properties.volume - made.properties.volume
        val straight = section * (LONG - RADIUS)
        assertTrue((gone - straight) / section in 0.0..PI * RADIUS, "$gone for $straight")
    }

    /** Five arcs on a ball, two of them in line: the face filled between them keeps to them and meets the ball smoothly there. */
    @Test
    fun aHoleOfFiveEdgesIsFilledSmoothly() {
        val ball = Sphere(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), BALL)
        val turned = listOf(-0.5 to -0.4, 0.5 to -0.4, 0.5 to 0.4, 0.1 to 0.4, -0.5 to 0.4).map { (x, y) ->
            Vec3(x, y, 1.0).normalized() * BALL
        }
        val rims = turned.indices.map { i ->
            val (from, to) = turned[i] to turned[(i + 1) % turned.size]
            val up = (from cross to).normalized()
            val arc = Circle(Frame(Vec3.ZERO, from.normalized(), up cross from.normalized()), BALL)
            FillRim(arc, 0.0 to arc.parameter(to)) { ball.normal(ball.parameters(it)) }
        }
        val surface = assertNotNull(SmoothFill(rims, 1e-6).surface)
        val off = STEPS.maxOf { s -> rims.maxOf { rim -> rim.point(s).let { surface.point(surface.parameters(it)).distanceTo(it) } } }
        assertEquals(0.0, off, 2e-6)
        val bent = STEPS.maxOf { s ->
            rims.maxOf { rim -> asin((surface.normal(surface.parameters(rim.point(s))) cross rim.point(s).normalized()).length) }
        }
        assertEquals(0.0, bent, 1e-3)
        assertTrue(abs(ball.signedDistance(surface.point(surface.parameters(Vec3.Z * BALL)))) < BALL / 100)
    }

    private companion object {
        const val LONG = 10.0
        const val RADIUS = 1.0
        const val BALL = 5.0
        const val NEAR = 1e-6
        val STEPS = (1..9).map { it / 10.0 }
    }
}
