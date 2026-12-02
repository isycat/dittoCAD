package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Reimprint
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Faces meeting anew round a move, found by propagation from the cluster's rim ([Reimprint]): each result is checked
 * sound and against the volume the move must leave, including the traps a wrong rule builds as a sound solid.
 */
class ReimprintTest {
    private fun moved(body: Body, face: Face, by: Double): Body? = moved(body, mapOf(face to by))

    private fun moved(body: Body, by: Map<Face, Double>): Body? {
        val surfaces = by.map { (face, d) ->
            val plane = face.surface as Plane
            val outward = plane.frame.z * if (face.forward) 1.0 else -1.0
            face to Plane(plane.frame.copy(origin = plane.frame.origin + outward * d))
        }.toMap()
        val made = Reimprint(body, surfaces, Tolerance.DEFAULT).result()
        made?.let { namedWhereTheyWere(body, it, by.values.maxOf { d -> kotlin.math.abs(d) }) }
        // The same body however the pieces and seeds are ordered: each face with as many loops and edges.
        for (order in 1..SHUFFLES) {
            val again = Reimprint(body, surfaces, Tolerance.DEFAULT, order).result()
            assertEquals(made == null, again == null, "made alike in order $order")
            if (made != null && again != null) {
                assertNear(made.properties.volume, again.properties.volume, 1e-12, "volume alike in order $order:")
                assertEquals(shape(made), shape(again), "faces alike in order $order")
            }
        }
        return made
    }

    private fun shape(body: Body) = body.faces.map { face ->
        Triple(face.name.value, face.loops.size, face.loops.sumOf { it.coedges.size })
    }
        .sortedBy { it.first }

    /** Each face of [made] lies where the face it is named after lay, within the move: no name went to another place. */
    private fun namedWhereTheyWere(body: Body, made: Body, by: Double) = made.faces.forEach { face ->
        val was = body.faces.single { it.name == face.name }
        val middle = face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble()
        assertEquals(
            true,
            was.bounds.contains(middle, by + 1e-6) || was.bounds.grown(by * 4 + 1e-6).contains(middle),
            "${face.name} lies where it did",
        )
        val (n, m) = was.normalAt(was.edges.first().midpoint) to face.normalAt(face.edges.first().midpoint)
        assertNear(1.0, n dot m, 1e-9, "${face.name} faces the way it did:")
    }

    private fun sound(before: Body, after: Body?, what: String): Body {
        assertNotNull(after, "$what: made")
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT).map { it.message }, "$what: sound")
        return after
    }

    @Test
    fun aBoxFaceMovedOutKeepsItsShape() {
        val body = box(4.0, 3.0, 2.0)
        val top = body.faces.single { it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val made = sound(body, moved(body, top, 0.5), "box top out")
        assertNear(4.0 * 3.0 * 2.5, made.properties.volume, 1e-9, "volume:")
        assertEquals(6, made.faces.size)
    }

    private fun grooved(): Body {
        val corners = listOf(Vec2(-HALF, TOP + 1.0), Vec2(-HALF, TOP), Vec2(0.0, TOP - HALF), Vec2(HALF, TOP), Vec2(HALF, TOP + 1.0))
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        val vee = Solids.extrude(
            Profile(ProfileLoop.Path(corners.first(), path)),
            Frame(Vec3(0.0, LONG + 1.0, 0.0), Vec3.X, Vec3.Z),
            LONG + 2.0,
            "v",
        )
            .orThrow()
        return Booleans.subtract(box(WIDE, LONG, TOP, Vec3(-WIDE / 2, 0.0, 0.0), "block"), vee).orThrow()
    }

    private fun flank(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.normalAt(face.edges.first().midpoint).let { it.x > 0.5 && it.z > 0.5 }
    }

    @Test
    fun aGrooveFlankMovedALittleKeepsTheGroove() = listOf(0.1, 0.2).forEach { by ->
        val body = grooved()
        val made = sound(body, moved(body, flank(body), by), "groove flank by $by")
        val left = sqrt(2.0) * HALF - by
        assertNear(WIDE * LONG * TOP - left * left / 2 * LONG, made.properties.volume, 1e-9, "shallower by $by:")
        assertEquals(body.faces.size, made.faces.size, "faces at $by")
    }

    @Test
    fun aGrooveFlankMovedPastTheFarRimFillsIt() = listOf(sqrt(2.0) * HALF, sqrt(2.0) * HALF + 0.1, 2.0 * HALF).forEach { by ->
        val body = grooved()
        val made = sound(body, moved(body, flank(body), by), "groove flank by $by")
        assertNear(WIDE * LONG * TOP, made.properties.volume, 1e-9, "filled at $by:")
        assertEquals(6, made.faces.size, "a plain block's faces at $by")
    }

    /** A plate with a plus-shaped boss on it, or a plus-shaped pocket in it: the boss's top or the pocket's floor at [level]. */
    private fun plus(boss: Boolean): Body {
        val a = ARM / 2
        val b = SPAN / 2
        val corners = listOf(
            Vec2(-a, -b), Vec2(a, -b), Vec2(a, -a), Vec2(b, -a), Vec2(b, a), Vec2(a, a),
            Vec2(a, b), Vec2(-a, b), Vec2(-a, a), Vec2(-b, a), Vec2(-b, -a), Vec2(-a, -a),
        )
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        val plate = box(PLATE, PLATE, THICK, Vec3(-PLATE / 2, -PLATE / 2, 0.0), "plate")
        val (from, depth) = if (boss) THICK to RISE else (THICK - DIP) to DIP + 1.0
        val prism = Solids.extrude(
            Profile(ProfileLoop.Path(corners.first(), path)),
            Frame(Vec3(0.0, 0.0, from), Vec3.X, Vec3.Y),
            depth,
            "plus",
        )
            .orThrow()
        return (if (boss) Booleans.union(plate, prism) else Booleans.subtract(plate, prism)).orThrow()
    }

    private fun level(body: Body, z: Double): Face = body.faces.single { face ->
        face.surface is Plane && face.edges.all { kotlin.math.abs(it.midpoint.z - z) < 1e-9 } &&
            face.edges.any { kotlin.math.abs(it.midpoint.x) < SPAN / 2 + 1e-9 && kotlin.math.abs(it.midpoint.y) < SPAN / 2 + 1e-9 }
    }

    @Test
    fun aPlusBossTopMovedKeepsItsShape() = listOf(1.0, -0.5).forEach { by ->
        val body = plus(boss = true)
        val made = sound(body, moved(body, level(body, THICK + RISE), by), "plus boss top by $by")
        assertNear(PLATE * PLATE * THICK + PLUS_AREA * (RISE + by), made.properties.volume, 1e-9, "boss at $by:")
        assertEquals(body.faces.size, made.faces.size, "faces at $by")
    }

    @Test
    fun aPlusPocketFloorMovedKeepsItsShape() = listOf(0.5, -1.0).forEach { by ->
        val body = plus(boss = false)
        val made = sound(body, moved(body, level(body, THICK - DIP), by), "plus pocket floor by $by")
        assertNear(PLATE * PLATE * THICK - PLUS_AREA * (DIP - by), made.properties.volume, 1e-9, "pocket at $by:")
        // Moved down onto the plate's bottom, the floor and the bottom under it cancel: the pocket goes through.
        val through = THICK - DIP + by <= 0.0
        assertEquals(body.faces.size - if (through) 1 else 0, made.faces.size, "faces at $by")
    }

    @Test
    fun anLPrismTopMovedKeepsItsShape() = listOf(1.0, -0.5).forEach { by ->
        val corners = listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 1.0), Vec2(1.0, 1.0), Vec2(1.0, 3.0), Vec2(0.0, 3.0))
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        val body = Solids.extrude(Profile(ProfileLoop.Path(corners.first(), path)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2.0, "l").orThrow()
        val top = body.faces.single { face -> face.edges.all { kotlin.math.abs(kotlin.math.abs(it.midpoint.z) - 2.0) < 1e-9 } }
        val made = sound(body, moved(body, top, by), "L top by $by")
        assertNear(6.0 * (2.0 + by), made.properties.volume, 1e-9, "L at $by:")
        assertEquals(body.faces.size, made.faces.size, "faces at $by")
    }

    /** A square pyramid, as the two triangular prisms across each other that it is the common part of: [lean] moves one face out. */
    private fun pyramid(lean: Double = 0.0): Body {
        fun prism(across: Boolean, out: Double): Body {
            // The triangle's right side moved out along its normal by [out]: its foot moves out by out / sin of its slope.
            val slope = kotlin.math.atan2(APEX, BASE)
            val foot = BASE + out / kotlin.math.sin(slope)
            val tri = if (out == 0.0) {
                listOf(Vec2(-BASE, 0.0), Vec2(BASE, 0.0), Vec2(0.0, APEX))
            } else {
                // The left side stays; the right side, moved, meets it higher up.
                val k = kotlin.math.tan(slope)
                val x = (foot - BASE) / 2
                listOf(Vec2(-BASE, 0.0), Vec2(foot, 0.0), Vec2(x, k * (x + BASE)))
            }
            val path = (tri.drop(1) + tri.first()).map(Segment::LineTo)
            val frame = if (across) {
                Frame(
                    Vec3(0.0, BASE + 1.0, 0.0),
                    Vec3.X,
                    Vec3.Z,
                )
            } else {
                Frame(Vec3(-BASE - 1.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
            }
            val depth = 2 * BASE + 2.0
            return Solids.extrude(Profile(ProfileLoop.Path(tri.first(), path)), frame, depth, if (across) "px" else "py").orThrow()
        }
        return Booleans.intersect(prism(true, lean), prism(false, 0.0)).orThrow()
    }

    @Test
    fun aPyramidFaceMovedOutSplitsItsApex() = listOf(0.3, -0.3).forEach { by ->
        val body = pyramid()
        val face = body.faces.single { f -> f.surface is Plane && f.normalAt(f.edges.first().midpoint).let { it.x > 0.5 && it.z > 0.1 } }
        val made = sound(body, moved(body, face, by), "pyramid face by $by")
        assertNear(pyramid(by).properties.volume, made.properties.volume, 1e-9, "pyramid at $by:")
        assertEquals(pyramid(by).faces.size, made.faces.size, "faces at $by")
    }

    @Test
    fun bothGrooveFlanksMovedIn() = listOf(0.1, 0.2).forEach { by ->
        val body = grooved()
        val flanks = body.faces.filter { face ->
            face.surface is Plane &&
                face.normalAt(face.edges.first().midpoint).let { kotlin.math.abs(it.x) > 0.5 && it.z > 0.5 }
        }
        val made = sound(body, moved(body, flanks.associateWith { by }), "both flanks by $by")
        // The groove stays a right isosceles triangle, its corner risen along the middle by the move times root two:
        // its area the square of its depth.
        // Moved further than that closes it, both flanks gone, the top whole: no ridge stands above it.
        val deep = maxOf(0.0, HALF - sqrt(2.0) * by)
        assertNear(WIDE * LONG * TOP - deep * deep * LONG, made.properties.volume, 1e-9, "both by $by:")
    }

    /** A block with a rectangular pocket in its side near the top: the top moved down to just above it, and into it. */
    @Test
    fun aTopMovedDownPastAPocketInTheSideMeetsIt() {
        val body = Booleans.subtract(
            box(4.0, 4.0, 4.0, Vec3(-2.0, -2.0, 0.0), "b"),
            box(1.0, 1.0, 1.0, Vec3(1.5, -0.5, 2.5), "p"),
        ).orThrow()
        val top = body.faces.single { face -> face.edges.all { kotlin.math.abs(it.midpoint.z - 4.0) < 1e-9 } }
        // Whatever this rule makes is sound and holds the volume left; where it makes nothing, another way must.
        moved(body, top, -0.4)?.let { assertNear(4.0 * 4.0 * 3.6 - 0.5, sound(body, it, "top down 0.4").properties.volume, 1e-9, "above:") }
        moved(body, top, -0.7)?.let { assertNear(4.0 * 4.0 * 3.3 - 0.4, sound(body, it, "top down 0.7").properties.volume, 1e-9, "into:") }
    }

    /** A frustum whose sides lean shallowly, a small flat pocket in one side: its top moved down. */
    @Test
    fun aShallowFrustumWithAPocketInASideIsNotTurnedIntoAPyramid() {
        val corners = listOf(Vec2(-6.0, 0.0), Vec2(6.0, 0.0), Vec2(2.0, 2.0), Vec2(-2.0, 2.0))
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        val prism = Solids.extrude(
            Profile(ProfileLoop.Path(corners.first(), path)),
            Frame(Vec3(0.0, 3.0, 0.0), Vec3.X, Vec3.Z),
            6.0,
            "f",
        ).orThrow()
        // A shallow pit in the right side, its mouth a little below the top's rim.
        val pit = box(0.6, 1.0, 0.9, Vec3(3.0, -0.5, 0.3), "pit")
        val body = Booleans.subtract(prism, pit).orThrow()
        val top = body.faces.single { face -> face.edges.all { kotlin.math.abs(it.midpoint.z - 2.0) < 1e-9 } }
        // Down 1, its rim runs out 2 along the leaning side, past the pit's mouth.
        val made = moved(body, top, -1.0) ?: return
        sound(body, made, "frustum top down")
        val expected = Booleans.subtract(
            Booleans.subtract(prism, box(20.0, 20.0, 2.0, Vec3(-10.0, -10.0, 1.0), "cut")).orThrow(),
            pit,
        ).orThrow()
        assertNear(expected.properties.volume, made.properties.volume, 1e-9, "frustum cut down:")
    }

    private companion object {
        const val BASE = 2.0
        const val APEX = 3.0
        const val SHUFFLES = 6
        const val PLATE = 20.0
        const val THICK = 3.0
        const val RISE = 2.0
        const val DIP = 2.0
        const val ARM = 2.0
        const val SPAN = 8.0
        const val PLUS_AREA = 2 * ARM * SPAN - ARM * ARM

        const val WIDE = 10.0
        const val LONG = 6.0
        const val TOP = 4.0
        const val HALF = 0.25
    }
}
