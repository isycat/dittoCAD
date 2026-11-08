package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Rolling-ball fillets along closed edges between any faces, against volumes integrated independently in tube
 * coordinates round the ball's centre path: a point of the blend's section at distance ρ in direction w from the centre
 * sweeps `(1 - ρ w·κ) ds`, κ the path's curvature vector, and the section runs from the ball out to the faces.
 */
class SweepTest {
    private fun simpson(from: Double, to: Double, steps: Int = 400, f: (Double) -> Double): Double {
        val h = (to - from) / steps
        return (0..steps).sumOf { i ->
            f(from + h * i) * if (i == 0 || i == steps) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * h / 3
    }

    /** A periodic integrand over one turn, by the trapezoid rule, which converges geometrically for it. */
    private fun turn(steps: Int = 256, f: (Double) -> Double) = (0 until steps).sumOf { f(2 * PI * it / steps) } * 2 * PI / steps

    private fun bisect(a: Double, b: Double, f: (Double) -> Double): Double = (0 until 200).fold(a to b) { (lo, hi), _ ->
        val mid = (lo + hi) / 2
        if ((f(lo) <= 0.0) == (f(mid) <= 0.0)) mid to hi else lo to mid
    }.let { (it.first + it.second) / 2 }

    /** A centre path over one turn of its parameter, with its first two derivatives. */
    private class Path(val point: (Double) -> Vec3, val velocity: (Double) -> Vec3, val acceleration: (Double) -> Vec3)

    /**
     * A fillet's section at each parameter: directions from [first] (towards one face) to [second] (towards the other),
     * a ray from the centre in direction w meeting the first face after [toFirst] and the second after [toSecond].
     */
    private class Section(
        val first: (Double) -> Vec3,
        val second: (Double) -> Vec3,
        val toFirst: (Double, Vec3) -> Double,
        val toSecond: (Double, Vec3) -> Double,
    )

    private fun sectionVolume(r: Double, path: Path, section: Section): Double = turn { t ->
        val (v, a) = path.velocity(t) to path.acceleration(t)
        val speed = v.length
        val kappa = (a - v * ((a dot v) / (speed * speed))) / (speed * speed)
        val e1 = section.first(t)
        val e2 = (section.second(t) - e1 * (section.second(t) dot e1)).normalized()
        val wedge = acos((section.second(t) dot e1).coerceIn(-1.0, 1.0))
        val direction = { phi: Double -> e1 * cos(phi) + e2 * sin(phi) }
        val swept = { phi: Double ->
            val w = direction(phi)
            val reach = minOf(section.toFirst(t, w), section.toSecond(t, w))
            (reach * reach - r * r) / 2 - (w dot kappa) * (reach * reach * reach - r * r * r) / 3
        }
        val kink = bisect(0.0, wedge) { phi -> direction(phi).let { section.toFirst(t, it) - section.toSecond(t, it) } }
        speed * (simpson(0.0, kink, f = swept) + simpson(kink, wedge, f = swept))
    }

    /** Where the ray from [c] along [w] first meets the cylinder of [size] about the line through the origin along [axis] beyond [c]. */
    private fun cylinderHit(c: Vec3, w: Vec3, axis: Vec3, size: Double, inside: Boolean): Double {
        val (cc, ww) = (c - axis * (c dot axis)) to (w - axis * (w dot axis))
        val (a, b) = (ww dot ww) to (cc dot ww)
        val disc = b * b - a * ((cc dot cc) - size * size)
        if (disc < 0.0 || a == 0.0) return Double.POSITIVE_INFINITY
        return (if (inside) (-b + sqrt(disc)) / a else (-b - sqrt(disc)) / a).takeIf { it > 0.0 } ?: Double.POSITIVE_INFINITY
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** A cylinder of radius R cut by a plane through its axis at height 15, tilted 0.4 rad: its slanted rim filleted. */
    @Test
    fun aSlantedRimFilletedSweepsAPipeRoundAnEllipse() {
        val (radius, r, tilt, height) = listOf(10.0, 1.0, 0.4, 15.0)
        val slanted = Booleans.subtract(
            cylinder(radius, 20.0),
            box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
                .transformed(Transform.translation(Vec3(0.0, 0.0, height)) after Transform.rotation(Vec3.X, tilt)),
        ).orThrow()
        val rim = Blends.edgesBetween(slanted, FaceName("cylinder.side0"), FaceName("cut.bottom"))
        val filleted = Blends.fillet(slanted, rim, r, "f").orThrow()
        assertTrue(filleted.faces.any { it.surface is Pipe }, "the fillet is a pipe round the ellipse its ball's centre runs on")
        val normal = Vec3(0.0, -sin(tilt), cos(tilt))
        val ring = radius - r
        val centre = { t: Double -> Vec3(ring * cos(t), ring * sin(t), (height * cos(tilt) - r - normal.y * ring * sin(t)) / normal.z) }
        val path = Path(
            centre,
            { t -> Vec3(-ring * sin(t), ring * cos(t), -normal.y * ring * cos(t) / normal.z) },
            { t -> Vec3(-ring * cos(t), -ring * sin(t), normal.y * ring * sin(t) / normal.z) },
        )
        val section = Section(
            { normal },
            { t -> Vec3(cos(t), sin(t), 0.0) },
            { _, w -> if ((normal dot w) > 0.0) r / (normal dot w) else Double.POSITIVE_INFINITY },
            { t, w -> cylinderHit(centre(t), w, Vec3.Z, radius, inside = true) },
        )
        val volume = PI * radius * radius * height - sectionVolume(r, path, section)
        assertNear(volume, checkedProperties(filleted).volume, relative = 1e-8, what = "the slanted rim's fillet")
        assertTrue(abs(meshVolume(filleted) / volume - 1) < 2e-3, "mesh volume ${meshVolume(filleted)}")
    }

    private val big = 10.0
    private val small = 4.0
    private val teeRadius = 1.5

    /** A pipe of radius 4 teed into one of radius 10. */
    private fun tee(): Body = Booleans.union(
        cylinder(big, 40.0, Frame(Vec3(0.0, 0.0, -20.0), Vec3.X, Vec3.Y), "a"),
        cylinder(small, 25.0, Frame.fromZ(Vec3.ZERO, Vec3.X, Vec3.Y), "b"),
    ).orThrow()

    /** The tee's volume with its junction filleted, integrated in tube coordinates round the ball's centre path. */
    private fun filletedTeeVolume(): Double {
        val r = teeRadius
        val (outer, inner) = (big + r) to (small + r)
        val x = { t: Double -> sqrt(outer * outer - inner * inner * cos(t) * cos(t)) }
        val dx = { t: Double -> inner * inner * cos(t) * sin(t) / x(t) }
        val centre = { t: Double -> Vec3(x(t), inner * cos(t), inner * sin(t)) }
        val path = Path(
            centre,
            { t -> Vec3(dx(t), -inner * sin(t), inner * cos(t)) },
            { t -> Vec3((inner * inner * cos(2 * t) - dx(t) * dx(t)) / x(t), -inner * cos(t), -inner * sin(t)) },
        )
        val section = Section(
            { t -> Vec3(centre(t).x, centre(t).y, 0.0).normalized() * -1.0 },
            { t -> Vec3(0.0, centre(t).y, centre(t).z).normalized() * -1.0 },
            { t, w -> cylinderHit(centre(t), w, Vec3.Z, big, inside = false) },
            { t, w -> cylinderHit(centre(t), w, Vec3.X, small, inside = false) },
        )
        val core = simpson(-PI / 2, PI / 2, 4000) { phi ->
            val y = small * sin(phi)
            4 * sqrt(big * big - y * y) * small * cos(phi) * small * cos(phi)
        }
        return PI * big * big * 40.0 + PI * small * small * 25.0 - core / 2 + sectionVolume(r, path, section)
    }

    /** The tee's junction, a concave edge, filleted: a pipe round a traced curve. */
    @Test
    fun aTeesJunctionFilletedSweepsAPipeRoundATracedCurve() {
        val tee = tee()
        val filleted = Blends.fillet(tee, Blends.edgesBetween(tee, FaceName("a.side0"), FaceName("b.side0")), teeRadius, "f").orThrow()
        assertTrue(filleted.faces.any { it.surface is Pipe }, "the fillet is a pipe round its traced centre path")
        val volume = filletedTeeVolume()
        assertNear(volume, checkedProperties(filleted).volume, relative = 1e-8, what = "the tee's junction fillet")
        assertTrue(abs(meshVolume(filleted) / volume - 1) < 2e-3, "mesh volume ${meshVolume(filleted)}")
    }

    /** The tee cut in half across its junction: the fillet on the open half of the junction ends on the cut face, half the whole. */
    @Test
    fun aFilletOnAnOpenEdgeBetweenCurvedFacesEndsOnTheFaceAtEachCorner() {
        val half = Booleans.subtract(tee(), box(100.0, 50.0, 100.0, Vec3(-50.0, -50.0, -50.0), "cut")).orThrow()
        val junction = Blends.edgesBetween(half, FaceName("a.side0"), FaceName("b.side0"))
        val filleted = Blends.fillet(half, junction, teeRadius, "f").orThrow()
        assertNear(filletedTeeVolume() / 2, checkedProperties(filleted).volume, relative = 1e-8, what = "half the tee's filleted junction")
    }

    /**
     * A circular segment's arc edge filleted ends at its corners, cut by the chord's face: the fillet's section
     * revolved, kept where the chord's side lies, so a circle of radius ρ in it keeps an arc of 2 acos(d / ρ).
     */
    @Test
    fun anArcFilletedEndsOnTheFaceAtEachCorner() {
        val (radius, chord, height, r) = listOf(10.0, 4.0, 6.0, 1.5)
        val half = sqrt(radius * radius - chord * chord)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(chord, -half),
                listOf(Segment.ArcTo(Vec2(chord, half), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(chord, -half))),
            ),
        )
        val segment = Solids.extrude(profile, Frame.WORLD, height, "seg").orThrow()
        val arc = Blends.edgesBetween(segment, FaceName("seg.top"), FaceName("seg.side0"))
        val filleted = Blends.fillet(segment, arc, r, "f").orThrow()
        val angle = acos(chord / radius)
        val before = height * radius * radius * (2 * angle - sin(2 * angle)) / 2
        val removed = simpson(0.0, PI / 2, 2000) { phi ->
            val rho = radius - r + r * sin(phi)
            2 * acos(chord / rho) * rho * (r - r * cos(phi)) * r * cos(phi)
        }
        assertNear(before - removed, checkedProperties(filleted).volume, what = "an arc's fillet ending on the chord's face")
        assertTrue(abs(meshVolume(filleted) / (before - removed) - 1) < 2e-3, "mesh volume ${meshVolume(filleted)}")
    }

    /**
     * A box's edge filleted with a radius growing from 2 to 5 along it: the balls' centres keep to a line, so the blend
     * is a cone. Each slice square to the edge loses the area between the faces and the cone, found along rays from the
     * edge, each meeting the cone where a quadratic in its length vanishes.
     */
    @Test
    fun aRadiusGrowingAlongAnEdgeSweepsACone() {
        val (from, to) = 2.0 to 5.0
        val body = box(40.0, 30.0, 20.0)
        val front = Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side0"))
        val filleted = Blends.filletVarying(body, front, from, to, "f").orThrow()
        assertTrue(filleted.faces.any { it.surface is dittocad.kernel.geometry.Cone }, "the blend is a cone")
        val edge = front.single()
        val (xs, xe) = edge.startVertex.position.x to edge.endVertex.position.x
        val radius = { x: Double -> from + (to - from) * (x - xs) / (xe - xs) }
        val centre = { x: Double -> Vec3(x, radius(x), 20.0 - radius(x)) }
        val start = centre(xs)
        val axis = (centre(xe) - start).normalized()
        val rate = (to - from) / start.distanceTo(centre(xe))
        val cosine = sqrt(1 - rate * rate)
        val reach = { x: Double, phi: Double ->
            val w0 = Vec3(x, 0.0, 20.0) - start
            val d = Vec3(0.0, cos(phi), -sin(phi))
            val (v0, dv) = (w0 dot axis) to (d dot axis)
            val (g0, g1) = (from + rate * v0) / cosine to rate * dv / cosine
            val a = 1 - dv * dv - g1 * g1
            val b = (w0 dot d) - v0 * dv - g0 * g1
            val c = (w0 dot w0) - v0 * v0 - g0 * g0
            (-b - sqrt(maxOf(0.0, b * b - a * c))) / a
        }
        val removed = simpson(0.0, 40.0, 200) { x ->
            simpson(0.0, PI, 400) { theta ->
                val t = reach(x, PI / 4 * (1 - cos(theta)))
                t * t / 2 * PI / 4 * sin(theta)
            }
        }
        assertNear(24000.0 - removed, checkedProperties(filleted).volume, relative = 1e-8, what = "a fillet of growing radius")
        assertTrue(abs(meshVolume(filleted) / (24000.0 - removed) - 1) < 2e-3, "mesh volume ${meshVolume(filleted)}")
    }

    /**
     * A slanted rim chamfered: each face cut a distance d from the edge in the edge's normal planes, straight across
     * between. In each normal plane the cut-off region runs from the edge along the plane's straight trace to its cut, across
     * to the wall's cut and back down the wall's own trace, an ellipse arc; its area and first moment, by Green's theorem,
     * sweep the volume in tube coordinates round the rim.
     */
    @Test
    fun aSlantedRimChamferedCutsEachFaceAtItsDistanceInTheNormalPlanes() {
        val (radius, d, tilt, height) = listOf(10.0, 1.0, 0.4, 15.0)
        val slanted = Booleans.subtract(
            cylinder(radius, 20.0),
            box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
                .transformed(Transform.translation(Vec3(0.0, 0.0, height)) after Transform.rotation(Vec3.X, tilt)),
        ).orThrow()
        val rim = Blends.edgesBetween(slanted, FaceName("cylinder.side0"), FaceName("cut.bottom"))
        val chamfered = Blends.chamfer(slanted, rim, d, "c").orThrow()
        val n = Vec3(0.0, -sin(tilt), cos(tilt))
        val removed = turn { theta -> chamferSlice(theta, radius, d, n, height * cos(tilt)) }
        assertNear(
            PI * radius * radius * height - removed,
            checkedProperties(chamfered).volume,
            relative = 1e-8,
            what = "a slanted rim's chamfer",
        )
        assertTrue(
            abs(meshVolume(chamfered) / (PI * radius * radius * height - removed) - 1) < 2e-3,
            "mesh volume ${meshVolume(chamfered)}",
        )
    }

    /** What the chamfer of a slanted rim cuts off per unit of the rim's parameter θ, in tube coordinates round the rim. */
    private fun chamferSlice(theta: Double, radius: Double, d: Double, n: Vec3, level: Double): Double {
        val e = Vec3(radius * cos(theta), radius * sin(theta), (level - n.y * radius * sin(theta)) / n.z)
        val v = Vec3(-radius * sin(theta), radius * cos(theta), -n.y * radius * cos(theta) / n.z)
        val a = Vec3(-radius * cos(theta), -radius * sin(theta), n.y * radius * sin(theta) / n.z)
        val speed = v.length
        val tangent = v / speed
        val kappa = (a - tangent * (a dot tangent)) / (speed * speed)
        val radial = Vec3(cos(theta), sin(theta), 0.0)
        val onPlane = (n cross tangent).normalized().let { if ((it dot radial) < 0.0) it else -it }
        val down = (radial cross tangent).normalized().let { if ((it dot n) < 0.0) it else -it }
        val m = tangent cross down
        val (wx, wy) = down.x to down.y
        val (mx, my) = m.x to m.y
        val trace = { s: Double ->
            val aa = mx * mx + my * my
            val bb = e.x * mx + e.y * my + s * (wx * mx + wy * my)
            val cc = s * s * (wx * wx + wy * wy)
            -cc / (bb + kotlin.math.sign(bb) * sqrt(bb * bb - aa * cc))
        }
        val slope = { s: Double ->
            val t = trace(s)
            val aa = mx * mx + my * my
            val fs = 2 * (wx * mx + wy * my) * t + 2 * s * (wx * wx + wy * wy)
            val ft = 2 * aa * t + 2 * (e.x * mx + e.y * my + s * (wx * mx + wy * my))
            -fs / ft
        }
        val reach = bisect(0.0, d) { s -> s * s + trace(s) * trace(s) - d * d }
        val wall = Vec2(reach, trace(reach))
        val plane = Vec2(onPlane dot down, onPlane dot m) * d
        // Green's theorem round edge → plane cut → wall cut → back down the wall's trace.
        val straight = { p: Vec2, q: Vec2 ->
            Triple(
                (p.x * q.y - q.x * p.y) / 2,
                (p.x * p.x + p.x * q.x + q.x * q.x) * (q.y - p.y) / 6,
                -(p.y * p.y + p.y * q.y + q.y * q.y) * (q.x - p.x) / 6,
            )
        }
        val legs = listOf(straight(Vec2(0.0, 0.0), plane), straight(plane, wall))
        val arc = simpson(reach, 0.0, 200) { s -> (s * slope(s) - trace(s)) / 2 }
        val arcX = simpson(reach, 0.0, 200) { s -> s * s * slope(s) / 2 }
        val arcY = simpson(reach, 0.0, 200) { s -> -trace(s) * trace(s) / 2 }
        val area = legs.sumOf { it.first } + arc
        val moment = down * (legs.sumOf { it.second } + arcX) + m * (legs.sumOf { it.third } + arcY)
        val sign = if (area < 0.0) -1.0 else 1.0
        return speed * sign * (area - (kappa dot moment))
    }
}
