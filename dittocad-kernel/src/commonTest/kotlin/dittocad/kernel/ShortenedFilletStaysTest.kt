package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Began
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.LooseKept
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A shaft with a flat, rounded where the two meet and round its top, the fillet along the flat's top a file's B-spline. */
class ShortenedFilletStaysTest {
    private fun part(): Pair<Body, Face> {
        val shaft = Solids.cylinder(RADIUS, HIGH, "shaft").orThrow()
        val beyond = Solids.box(Vec3(RADIUS, 4 * RADIUS, 2 * HIGH), "beyond", Frame.WORLD.copy(origin = Vec3(FLAT, -2 * RADIUS, -HIGH / 2)))
        val sharp = Booleans.subtract(shaft, beyond.orThrow()).orThrow()
        val corners = sharp.edges.filter { edge -> abs(edge.midpoint.z - HIGH / 2) < 1e-9 && abs(edge.midpoint.x - FLAT) < 1e-9 }
        val upright = Blends.fillet(sharp, corners, CORNER, "corner").orThrow()
        val top = upright.faces.single { face -> face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }
        val rounded = Blends.fillet(upright, top.edges, RIM, "rim").orThrow()
        val along = rounded.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.y) > 0.5 } == true }
        val written = Face(splineOf(along), true, along.loops, along.name, along.origins)
        return Body(rounded.faces.map { if (it === along) written else it }) to written
    }

    private fun splineOf(face: Face): BSplineSurface = (face.surface as Cylinder).let { round ->
        val heights = face.edges.map { (it.startVertex.position - round.frame.origin) dot round.frame.z }
        round.written(face.edges.first().midpoint, heights.min(), heights.max(), face.forward)
    }

    /**
     * The part's volume, less a constant: its outline is the shaft's, less the flat, drawn in by CORNER and out again, and the
     * rim's fillet takes its section along the whole outline, which turns once round whatever the radius.
     */
    private fun volume(radius: Double): Double {
        val (reach, flat) = (radius - CORNER) to (FLAT - CORNER)
        val (turn, half) = (PI - acos(flat / reach)) to sqrt(reach * reach - flat * flat)
        val round = 2 * (reach * turn + half)
        return (reach * reach * turn + flat * half + round * CORNER) * HIGH - round * RIM * RIM * (1 - PI / 4)
    }

    /** The shaft moved out draws the fillet along the flat longer, and moved in shorter: only the longer one is rolled anew. */
    @Test
    fun theFilletMadeShorterKeepsItsSurface() {
        val (body, along) = part()
        val shaft = body.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - RADIUS) < 1e-9 } == true }
        for (by in listOf(0.5, -0.5)) {
            val move = FaceMoves.moverOf(body, shaft.name, if (by < 0.0) -1.0 else 1.0, Tolerance.DEFAULT)(abs(by))
            val made = Resurfacing(body, move, Tolerance.DEFAULT).result()
            assertTrue(BodyCheck.findings(made).isEmpty(), "moved $by")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "no step, moved $by")
            assertEquals(volume(RADIUS + by) - volume(RADIUS), made.properties.volume - body.properties.volume, 1e-6, "moved $by")
            assertEquals(by < 0.0, assertNotNull(made.faceCalled(along.name)).surface == along.surface, "its surface kept, moved $by")
        }
    }

    /**
     * The part cut off across the flat's fillet by two flat ends at a shallow angle, which meet across it [split] up, the
     * upper of them written as a spline [STRAY] off its edges: the faces there truly meet many times as far from the
     * corner the file drew.
     */
    private fun ended(split: Double): Body {
        val beyond = Vec3(4 * RADIUS, 4 * RADIUS, 4 * RADIUS)
        val level = Frame.WORLD.copy(origin = Vec3(-2 * RADIUS, 0.0, -2 * RADIUS))
        val leant = Vec3(0.0, cos(LEAN), sin(LEAN))
        val down = Vec3.X cross leant
        val sloped = Frame(Vec3(-2 * RADIUS, 0.0, split) - down * (2 * RADIUS), Vec3.X, leant)
        val behind = Frame.WORLD.copy(origin = Vec3(-4 * RADIUS, -2 * RADIUS, -2 * RADIUS))
        val cut = listOf(level, sloped, behind).fold(part().first) { left, frame ->
            Booleans.subtract(left, Solids.box(beyond, "cut", frame).orThrow()).orThrow()
        }
        val end = cut.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).distanceTo(leant) < 1e-9 }
        val at = end.edges.first().midpoint + leant * STRAY
        val sides = listOf(-RADIUS, RADIUS)
        val net = sides.map { u -> sides.map { v -> at + Vec3.X * u + down * v } }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val written = BSplineSurface(1, 1, knots, knots, net)
        val forward = (written.normal(Vec2(0.5, 0.5)) dot leant) > 0.0
        return Body(cut.faces.map { if (it === end) Face(written, forward, it.loops, it.name, it.origins) else it })
    }

    /**
     * The corner the fillet ends at stays where the file drew it while the surface it is rolled on anew passes it there.
     * One that passes beside it moves the corner, and so may one that only touches the face beside it there, as it does the
     * top: along that the corner slides with the surface still near.
     */
    @Test
    fun aLooseCornerStaysWhereTheFilletRolledAnewStillPassesIt() {
        val body = ended(SPLIT)
        val fillet = body.faces.single { face -> face.surface is BSplineSurface && face.edges.any { it.curve is Circle } }
        val level = { up: Double -> body.vertices.filter { abs(it.position.y) < 1e-6 && abs(it.position.z - up) < 1e-6 } }
        val corner = level(SPLIT).maxBy { it.position.x }
        val rolled = { radius: Double -> Cylinder(Frame.fromZ(Vec3(FLAT - RIM, 0.0, HIGH - RIM), Vec3.Y), radius) }
        val kept = { radius: Double, of: Body, at: Vertex ->
            val surfaces = of.faces.associateWith { if (it.name == fillet.name) rolled(radius) else it.surface }
            LooseKept(Began(of), surfaces, emptySet(), Tolerance.DEFAULT).at(at, of.facesAt.getValue(at))
        }
        assertTrue(kept(RIM, body, corner), "rolled where it was drawn")
        assertFalse(kept(RIM + STRAY, body, corner), "passing beside the corner")
        val touching = body.vertices.filter { abs(it.position.z - HIGH) < 1e-6 && fillet in body.facesAt.getValue(it) }
        assertTrue(touching.isNotEmpty())
        touching.forEach { assertFalse(kept(RIM, body, it), "where it only touches the top") }
    }

    private companion object {
        const val SPLIT = 7.85
        const val LEAN = 0.15
        const val STRAY = 1e-4
        const val RADIUS = 10.0
        const val HIGH = 8.0
        const val FLAT = 5.0
        const val CORNER = 2.0
        const val RIM = 0.5
    }
}
