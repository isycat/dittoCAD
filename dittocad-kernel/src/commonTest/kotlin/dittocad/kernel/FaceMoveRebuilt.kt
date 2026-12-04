package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs

/**
 * Face drags whose answer is the same solid built again with one size changed: a boss's top dragged up is the boss built
 * taller, its fillets and chamfers riding along at their size. The second build never moves a face, so it checks the
 * drag independently, on the shapes where the comparison sweeps refuse most: fillets at a face's foot and rim, cones
 * and tori round holes and bosses (a countersink is a chamfer and keeps its size), shoulders of turned parts, and leaning
 * walls under a rounded rim. Where the second build itself fails, the drag must still come out sound.
 */
object FaceMoveRebuilt {
    /** A solid built from named [sizes] by [build], and the drags that each change sizes. */
    class Part(val name: String, val sizes: Map<String, Double>, val build: (Map<String, Double>) -> Body, val drags: List<Change>)

    /**
     * The face [face] finds on the built solid, moved [by] along its outward normal: the solid built with [change] made to
     * its sizes. Where [flat], the face is a plane, carried whole as a drag carries it, and must lie where it was sent;
     * else it is offset, as a round face is made wider or narrower.
     */
    class Change(
        val what: String,
        val by: Double,
        val face: (Body, Map<String, Double>) -> FaceName,
        val flat: Boolean,
        val change: (Map<String, Double>) -> Map<String, Double>,
    )

    /** Every part's drags, each with the volume of the solid built again as its answer. */
    fun drags(): List<FaceMoveFamilies.Drag> = PARTS.flatMap { part ->
        val body = part.build(part.sizes)
        part.drags.map { drag ->
            val again = runCatching { part.build(drag.change(part.sizes)) }.getOrNull()
            val face = drag.face(body, part.sizes)
            val answer =
                again?.let { FaceMoveFamilies.Answer.Made(MassProperties.of(it).volume, drag.flat) } ?: FaceMoveFamilies.Answer.Sound
            FaceMoveFamilies.Drag("built again", "${part.name}: ${drag.what}", body, face, drag.by, answer, offset = !drag.flat)
        }
    }

    private fun Map<String, Double>.with(vararg changed: Pair<String, Double>) = this + changed.map { (k, d) -> k to getValue(k) + d }

    /** The flat face whose outward normal is [normal] and whose plane lies [at] along it; the largest where several do. */
    private fun flat(body: Body, normal: Vec3, at: Double): FaceName = body.faces.filter { face ->
        val plane = face.surface as? Plane ?: return@filter false
        val n = outward(face)
        (n dot normal) > 1 - CLOSE && abs((plane.frame.origin dot n) - at) <= CLOSE
    }.maxBy { it.boundedArea() }.name

    /** The cylindrical face of radius [radius] about the vertical axis through [x], [y]. */
    private fun round(body: Body, radius: Double, x: Double, y: Double): FaceName = body.faces.first { face ->
        val c = face.surface as? Cylinder ?: return@first false
        abs(c.radius - radius) <= CLOSE && abs(c.frame.origin.x - x) <= CLOSE && abs(c.frame.origin.y - y) <= CLOSE
    }.name

    private fun outward(face: Face): Vec3 = face.normalAt(face.edges.firstOrNull()?.midpoint ?: face.bounds.center)

    /** The edges where a face of [a] meets a face of [b]. */
    private fun between(body: Body, a: (Face) -> Boolean, b: (Face) -> Boolean): List<Edge> = body.edges.filter { edge ->
        body.facesOn(edge).let { faces -> faces.any(a) && faces.any(b) }
    }

    private fun isFlat(normal: Vec3, at: Double) = { face: Face ->
        (face.surface as? Plane)?.let {
            (outward(face) dot normal) > 1 - CLOSE && abs((it.frame.origin dot outward(face)) - at) <= CLOSE
        } ==
            true
    }

    private val vertical = { face: Face -> (face.surface as? Plane)?.let { abs(outward(face).z) <= CLOSE } == true }

    private const val CLOSE = 1e-7

    private val UP = Vec3.Z

    private val DOWN = -Vec3.Z

    private const val X = 40.0

    private const val Y = 30.0

    /** A plate with a box boss, the boss's foot filleted and, given a rim, its top's rim too. */
    private fun boss(s: Map<String, Double>): Body {
        val (t, h) = s.getValue("t") to s.getValue("h")
        val plate = box(X, Y, t, name = "plate")
        val (x0, x1, y0, y1) = listOf("x0", "x1", "y0", "y1").map(s::getValue)
        val joined = Booleans.union(plate, box(x1 - x0, y1 - y0, h, Vec3(x0, y0, t), "boss")).orThrow()
        val foot = between(joined, isFlat(UP, t), vertical)
        val filleted = Blends.fillet(joined, foot, s.getValue("foot"), "foot").orThrow()
        val rim = s.getValue("rim").takeIf { it > 0.0 } ?: return filleted
        return Blends.fillet(filleted, between(filleted, isFlat(UP, t + h), { true }), rim, "rim").orThrow()
    }

    /** A plate with a box pocket, its floor's edges filleted. */
    private fun pocket(s: Map<String, Double>): Body {
        val (t, depth) = s.getValue("t") to s.getValue("depth")
        val (x0, x1, y0, y1) = listOf("x0", "x1", "y0", "y1").map(s::getValue)
        val cut = Booleans.subtract(
            box(X, Y, t, name = "plate"),
            box(x1 - x0, y1 - y0, depth + 1, Vec3(x0, y0, t - depth), "pocket"),
        ).orThrow()
        return Blends.fillet(cut, between(cut, isFlat(UP, t - depth), vertical), s.getValue("foot"), "floor").orThrow()
    }

    /** A plate with a round hole through it, countersunk at 45° from its top by [s] `sink`, or its rim rounded by `round`. */
    private fun hole(s: Map<String, Double>): Body {
        val (t, r) = s.getValue("t") to s.getValue("r")
        val at = Vec3(X / 2, Y / 2, 0.0)
        val holed = Booleans.subtract(
            box(X, Y, t, name = "plate"),
            cylinder(r, t + 2, Frame.WORLD.copy(origin = at - Vec3.Z), "hole"),
        ).orThrow()
        val round = s["round"]
        if (round != null) return Blends.fillet(holed, between(holed, isFlat(UP, t), { it.surface is Cylinder }), round, "rim").orThrow()
        val sink = s.getValue("sink")
        val profile = Profile.polygon(listOf(Vec2(0.0, t - sink), Vec2(r, t - sink), Vec2(r + sink + 1, t + 1), Vec2(0.0, t + 1)))
        val cone = Solids.revolve(profile, Frame(at, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "sink").orThrow()
        return Booleans.subtract(holed, cone).orThrow()
    }

    /** A plate with a round boss, its foot filleted and its top's rim chamfered. */
    private fun roundBoss(s: Map<String, Double>): Body {
        val (t, h, r) = listOf("t", "h", "r").map(s::getValue)
        val joined = Booleans.union(
            box(X, Y, t, name = "plate"),
            cylinder(r, h, Frame.WORLD.copy(origin = Vec3(X / 2, Y / 2, t)), "boss"),
        ).orThrow()
        val footed = Blends.fillet(joined, between(joined, isFlat(UP, t), { it.surface is Cylinder }), s.getValue("foot"), "foot").orThrow()
        return Blends.chamfer(footed, between(footed, isFlat(UP, t + h), { it.surface is Cylinder }), s.getValue("rim"), "rim").orThrow()
    }

    /** A turned shaft of two diameters, the shoulder's inner corner filleted and the small end chamfered. */
    private fun shaft(s: Map<String, Double>): Body {
        val (big, long, small, short) = listOf("big", "long", "small", "short").map(s::getValue)
        val profile = Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(big, 0.0),
                Vec2(big, long),
                Vec2(small, long),
                Vec2(small, long + short),
                Vec2(
                    0.0,
                    long + short,
                ),
            ),
        )
        val turned = Solids.revolve(
            profile,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "shaft",
        ).orThrow()
        val corner = between(turned, isFlat(UP, long), { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - small) <= CLOSE } == true })
        val filleted = Blends.fillet(turned, corner, s.getValue("foot"), "shoulder").orThrow()
        return Blends.chamfer(
            filleted,
            between(filleted, isFlat(UP, long + short), {
                it.surface is Cylinder
            }),
            s.getValue("end"),
            "end",
        ).orThrow()
    }

    /** A leaning-walled prism `h` high on an outline, its top's rim filleted. */
    private fun leaningRim(points: List<Vec2>, leans: List<Double>) = { s: Map<String, Double> ->
        val body = FaceMoveFamilies.leaning(points, leans, s.getValue("h"))
        Blends.fillet(body, between(body, isFlat(UP, s.getValue("h")), { true }), s.getValue("rim"), "rim").orThrow()
    }

    private val BOX_BOSS =
        mapOf("t" to 6.0, "h" to 8.0, "x0" to 15.0, "x1" to 25.0, "y0" to 10.0, "y1" to 20.0, "foot" to 2.0, "rim" to 0.0)

    private val BOSS_DRAGS = listOf(
        Change("boss top up", 3.0, { b, z -> flat(b, UP, z.getValue("t") + z.getValue("h")) }, true) { it.with("h" to 3.0) },
        Change("boss top down", -3.0, { b, z -> flat(b, UP, z.getValue("t") + z.getValue("h")) }, true) { it.with("h" to -3.0) },
        Change("boss side out", 2.0, { b, z -> flat(b, Vec3.X, z.getValue("x1")) }, true) { it.with("x1" to 2.0) },
        Change("boss side in", -2.0, { b, z -> flat(b, Vec3.X, z.getValue("x1")) }, true) { it.with("x1" to -2.0) },
        Change("plate top up", 2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to 2.0, "h" to -2.0) },
        Change("plate top down", -2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to -2.0, "h" to 2.0) },
        Change("plate bottom down", 2.0, { b, _ -> flat(b, DOWN, 0.0) }, true) { it.with("t" to 2.0) },
    )

    private val PARTS: List<Part> = listOf(
        Part("box boss, foot filleted", BOX_BOSS, ::boss, BOSS_DRAGS),
        Part("box boss, foot and rim filleted", BOX_BOSS + ("rim" to 1.5), ::boss, BOSS_DRAGS),
        Part(
            "pocket, floor filleted",
            mapOf("t" to 10.0, "depth" to 5.0, "x0" to 12.0, "x1" to 28.0, "y0" to 8.0, "y1" to 22.0, "foot" to 2.0),
            ::pocket,
            listOf(
                Change("floor up", 2.0, { b, z -> flat(b, UP, z.getValue("t") - z.getValue("depth")) }, true) { it.with("depth" to -2.0) },
                Change("floor down", -2.0, { b, z ->
                    flat(b, UP, z.getValue("t") - z.getValue("depth"))
                }, true) { it.with("depth" to 2.0) },
                // The pocket's wall at x1 faces into the pocket: along its outward normal it moves to smaller x.
                Change("wall into the pocket", 2.0, { b, z -> flat(b, -Vec3.X, -z.getValue("x1")) }, true) { it.with("x1" to -2.0) },
                Change("wall out of the pocket", -2.0, { b, z -> flat(b, -Vec3.X, -z.getValue("x1")) }, true) { it.with("x1" to 2.0) },
                Change("plate top up", 2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to 2.0, "depth" to 2.0) },
            ),
        ),
        Part(
            "countersunk hole",
            mapOf("t" to 8.0, "r" to 4.0, "sink" to 1.5),
            ::hole,
            listOf(
                Change("plate top up", 2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to 2.0) },
                Change("plate top down", -2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to -2.0) },
                // The hole's wall faces its axis: along its outward normal the hole narrows.
                Change("hole narrower", 1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to -1.0) },
                Change("hole wider", -1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to 1.0) },
            ),
        ),
        Part(
            "hole, rim rounded",
            mapOf("t" to 8.0, "r" to 4.0, "round" to 1.5),
            ::hole,
            listOf(
                Change("plate top up", 2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to 2.0) },
                Change("plate top down", -2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to -2.0) },
                Change("hole narrower", 1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to -1.0) },
                Change("hole wider", -1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to 1.0) },
            ),
        ),
        Part(
            "round boss, foot filleted, rim chamfered",
            mapOf("t" to 6.0, "h" to 8.0, "r" to 6.0, "foot" to 2.0, "rim" to 1.0),
            ::roundBoss,
            listOf(
                Change("boss top up", 3.0, { b, z -> flat(b, UP, z.getValue("t") + z.getValue("h")) }, true) { it.with("h" to 3.0) },
                Change("boss top down", -3.0, { b, z -> flat(b, UP, z.getValue("t") + z.getValue("h")) }, true) { it.with("h" to -3.0) },
                Change("boss wider", 1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to 1.0) },
                Change("boss narrower", -1.0, { b, z -> round(b, z.getValue("r"), X / 2, Y / 2) }, false) { it.with("r" to -1.0) },
                Change("plate top up", 2.0, { b, z -> flat(b, UP, z.getValue("t")) }, true) { it.with("t" to 2.0, "h" to -2.0) },
            ),
        ),
        Part(
            "stepped shaft, shoulder filleted, end chamfered",
            mapOf("big" to 8.0, "long" to 20.0, "small" to 5.0, "short" to 15.0, "foot" to 1.0, "end" to 0.8),
            ::shaft,
            listOf(
                Change("shoulder along", 3.0, { b, z ->
                    flat(b, UP, z.getValue("long"))
                }, true) { it.with("long" to 3.0, "short" to -3.0) },
                Change("shoulder back", -3.0, { b, z ->
                    flat(b, UP, z.getValue("long"))
                }, true) { it.with("long" to -3.0, "short" to 3.0) },
                Change("end out", 3.0, { b, z -> flat(b, UP, z.getValue("long") + z.getValue("short")) }, true) { it.with("short" to 3.0) },
                Change("small diameter up", 0.5, { b, z -> round(b, z.getValue("small"), 0.0, 0.0) }, false) { it.with("small" to 0.5) },
                Change("small diameter down", -0.5, { b, z ->
                    round(b, z.getValue("small"), 0.0, 0.0)
                }, false) { it.with("small" to -0.5) },
            ),
        ),
    ) + listOf("square", "pentagon").flatMap { shape ->
        val points = FaceMoveFamilies.OUTLINES.getValue(shape)
        listOf(-1, 1).map { sign ->
            val leans = List(points.size) { sign * FaceMoveFamilies.LEAN }
            Part(
                "$shape, walls leaning ${if (sign < 0) "in" else "out"}, rim filleted",
                mapOf("h" to FaceMoveFamilies.HEIGHT, "rim" to 1.5),
                leaningRim(points, leans),
                listOf(
                    Change("top up", 2.0, { b, z -> flat(b, UP, z.getValue("h")) }, true) { it.with("h" to 2.0) },
                    Change("top down", -2.0, { b, z -> flat(b, UP, z.getValue("h")) }, true) { it.with("h" to -2.0) },
                ),
            )
        }
    }
}
