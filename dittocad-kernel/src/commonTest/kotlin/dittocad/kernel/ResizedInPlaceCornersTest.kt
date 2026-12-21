package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * In-place fillet resizes across complex smooth corners: a torus over a cone beside a staying pipe or loose file
 * B-spline round, and a fillet whose secondary round ends at a three-round corner ball that keeps its own radius.
 */
class ResizedInPlaceCornersTest {
    /** A conical boss on a plate with a flat rib, the boss's foot rounded at [foot] and the rib's foot along it rounded after. */
    private fun coneBossWithRib(foot: Double): Body {
        val plate = box(40.0, 40.0, 4.0, Vec3(-20.0, -20.0, -4.0), "plate")
        val coneProfile = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(8.0, 0.0), Vec2(6.0, 10.0), Vec2(0.0, 10.0)),
        )
        val boss = Solids.revolve(coneProfile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "boss")
            .orThrow()
        val rib = box(16.0, 4.0, 8.0, Vec3(0.0, -2.0, 0.0), "rib")
        val base = Booleans.union(Booleans.union(plate, boss).orThrow(), rib).orThrow()
        val ring = base.edges.filter { edge ->
            edge.curve is Circle && abs(edge.midpoint.z) < ON && edge.startVertex.position.distanceTo(Vec3.ZERO) < 9.0
        }
        val ringed = Blends.fillet(base, ring, foot, "ring").orThrow()
        val ribSide = ringed.faces.first { face ->
            face.surface is Plane && face.normalAt(face.edges.first().midpoint).y > 0.5 && face.edges.first().midpoint.y < 10.0
        }
        val ribFoot = ribSide.edges.filter { edge ->
            val other = ringed.facesOn(edge).first { it !== ribSide }
            other.name.value.startsWith("ring") ||
                other.surface is Cone ||
                (other.surface is Plane && other.normalAt(edge.midpoint).z > 0.5)
        }
        return Blends.fillet(ringed, ribFoot, RIB_FOOT, "ribFoot").orThrow()
    }

    /** [body] with the staying pipe fillet along the cone rewritten as a bicubic B-spline approximation within file fit. */
    private fun withLooseSplineConeRound(body: Body): Body {
        val target = body.faces.first { face ->
            face.surface is Pipe && body.faces.any { other ->
                other.surface is Cone && face.edges.any { it in other.edges }
            }
        }
        val pipe = target.surface as Pipe
        val samples = target.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
            .map(pipe::parameters)
        val u0 = samples.minOf { it.x }
        val u1 = samples.maxOf { it.x }
        val vRef = samples.first().y
        val vs = samples.map { vRef + ((it.y - vRef + PI).mod(2.0 * PI) - PI) }
        val v0 = vs.min()
        val v1 = vs.max()
        val duScale = (u1 - u0) / BEZIER_DEGREE
        val dvScale = (4.0 / BEZIER_DEGREE) * tan((v1 - v0) / 4.0)
        val curveAlongV = { u: Double ->
            val p0 = pipe.point(Vec2(u, v0))
            val p1 = pipe.point(Vec2(u, v1))
            val t0 = pipe.derivatives(Vec2(u, v0)).second
            val t1 = pipe.derivatives(Vec2(u, v1)).second
            listOf(p0, p0 + t0 * dvScale, p1 - t1 * dvScale, p1)
        }
        val derivAlongU = { u: Double ->
            val step = (u1 - u0) * DERIV_STEP
            val left = curveAlongV(u - step)
            val right = curveAlongV(u + step)
            left.zip(right) { a, b -> (b - a) * (1.0 / (2.0 * step)) }
        }
        val startRow = curveAlongV(u0)
        val endRow = curveAlongV(u1)
        val startDu = derivAlongU(u0)
        val endDu = derivAlongU(u1)
        val net = listOf(
            startRow,
            startRow.zip(startDu) { p, d -> p + d * duScale },
            endRow.zip(endDu) { p, d -> p - d * duScale },
            endRow,
        )
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val spline = BSplineSurface(BEZIER_DEGREE, BEZIER_DEGREE, knots, knots, net)
        val replaced = Face(spline, target.forward, target.loops, target.name, target.origins)
        val maxStray = replaced.strays.values.maxOrNull() ?: 0.0
        assertTrue(maxStray > 1e-7 && maxStray < LOOSEST_FIT, "loose B-spline stray $maxStray within file fit")
        return Body(body.faces.map { face -> if (face === target) replaced else face })
    }

    /**
     * A torus fillet over a cone beside a secondary pipe round that meets a staying pipe round along the cone at a
     * four-face all-tangent corner resizes in place — whether the staying round is an exact pipe or a loose file
     * B-spline, and regardless of face order.
     */
    @Test
    fun aTorusOverAConeBesideAStayingOrLooseSplineRoundResizesInPlace() {
        val exact = coneBossWithRib(BOSS_FOOT)
        val loose = withLooseSplineConeRound(exact)
        val reversed = Body(loose.faces.asReversed())
        listOf(exact, loose, reversed).forEachIndexed { variant, body ->
            val ring = body.faces.filter { it.name.value.startsWith("ring") && it.surface is Torus }.mapTo(LinkedHashSet()) { it.name }
            assertTrue(ring.isNotEmpty(), "variant $variant: torus ring fillet")
            listOf(BOSS_FOOT + 0.4, BOSS_FOOT - 0.3).forEach { radius ->
                val (inPlace, fellBack) = RoundWork.inPlace to RoundWork.notInPlace
                val resized = Rounds.resize(body, ring, radius, alone = true).orThrow()
                assertEquals(1L, RoundWork.inPlace - inPlace, "variant $variant resized in place at $radius")
                assertEquals(0L, RoundWork.notInPlace - fellBack, "variant $variant never fell back at $radius")
                assertEquals(
                    emptyList<String>(),
                    BodyCheck.findings(resized).map { it.message },
                    "variant $variant sound at $radius",
                )
                assertNear(
                    checkedProperties(coneBossWithRib(radius)).volume,
                    checkedProperties(resized).volume,
                    what = "variant $variant resized to $radius:",
                )
            }
        }
    }

    /**
     * A step with a concave cylinder of radius [BIG_ROUND] meeting its right wall sharply, then all four edges meeting
     * at the front corner rounded at [BALL]: this places a corner sphere where the secondary torus round along the
     * large cylinder meets two smaller fixed cylinders.
     */
    private fun stepWithCornerBall(): Body {
        val rightX = STEP_X + BIG_ROUND
        val bigCentre = Vec2(rightX, STEP_Y + BIG_ROUND)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(rightX, 0.0)),
                    Segment.LineTo(Vec2(rightX, STEP_Y)),
                    Segment.ArcTo(Vec2(STEP_X, bigCentre.y), bigCentre, counterclockwise = false),
                    Segment.LineTo(Vec2(STEP_X, STEP_HEIGHT)),
                    Segment.LineTo(Vec2(0.0, STEP_HEIGHT)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val extruded = Solids.extrude(profile, Frame.WORLD, STEP_LENGTH, "step").orThrow()
        val front = extruded.faces.single { face ->
            face.surface is Plane && face.normalAt(face.edges.first().midpoint).z < -0.5
        }
        val right = extruded.faces.single { face ->
            face.surface is Plane && face.normalAt(face.edges.first().midpoint).x > 0.5 &&
                abs(face.edges.first().midpoint.x - rightX) < ON
        }
        val big = extruded.faces.single { face ->
            face.surface is Cylinder && abs((face.surface as Cylinder).radius - BIG_ROUND) < ON
        }
        val stepWall = extruded.faces.single { face ->
            face.surface is Plane && face.normalAt(face.edges.first().midpoint).x > 0.5 &&
                abs(face.edges.first().midpoint.x - STEP_X) < ON
        }
        val toRound = Blends.edgesBetween(extruded, big.name, right.name) +
            Blends.edgesBetween(extruded, front.name, right.name) +
            Blends.edgesBetween(extruded, front.name, big.name) +
            Blends.edgesBetween(extruded, front.name, stepWall.name)
        return Blends.fillet(extruded, toRound, BALL, "rim").orThrow()
    }

    /**
     * A fillet whose secondary torus round meets two staying rounds at a corner sphere resizes in place: the sphere
     * keeps its own radius and moves to where the remade secondary round and the two staying rounds meet.
     */
    @Test
    fun aFilletWithASecondaryRoundEndingAtACornerBallResizesInPlace() {
        val body = stepWithCornerBall()
        assertEquals(emptyList<String>(), BodyCheck.findings(body).map { it.message }, "input solid sound")
        val originalBall = body.faces.single { it.surface is Sphere }
        assertNear(BALL, (originalBall.surface as Sphere).radius, ON, "corner sphere radius")
        val big = body.faces.single { face ->
            face.surface is Cylinder && abs((face.surface as Cylinder).radius - BIG_ROUND) < ON
        }
        val (inPlace, fellBack) = RoundWork.inPlace to RoundWork.notInPlace
        val shrunk = Rounds.resize(body, setOf(big.name), BIG_ROUND - 0.5, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "shrunk in place")
        assertEquals(0L, RoundWork.notInPlace - fellBack, "never fell back on shrink")
        assertEquals(emptyList<String>(), BodyCheck.findings(shrunk).map { it.message }, "shrunk solid sound")
        val shrunkBall = shrunk.faces.single { it.surface is Sphere }
        assertNear(BALL, (shrunkBall.surface as Sphere).radius, ON, "corner sphere kept its own radius")
        val shrunkTorus = shrunk.faces.single { it.surface is Torus }.surface as Torus
        assertNear(BIG_ROUND - 0.5 + BALL, shrunkTorus.major, ON, "secondary torus followed resized cylinder")
        assertTrue(checkedProperties(shrunk).volume < checkedProperties(body).volume, "shrinking a concave fillet removes material")
        val (backInPlace, backFellBack) = RoundWork.inPlace to RoundWork.notInPlace
        val back = Rounds.resize(shrunk, setOf(big.name), BIG_ROUND, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - backInPlace, "restored in place")
        assertEquals(0L, RoundWork.notInPlace - backFellBack, "never fell back on restore")
        assertNear(checkedProperties(body).volume, checkedProperties(back).volume, what = "round-trip back to $BIG_ROUND:")
    }

    private companion object {
        const val ON = 1e-6
        const val BOSS_FOOT = 1.0
        const val RIB_FOOT = 0.3
        const val BEZIER_DEGREE = 3
        const val DERIV_STEP = 1e-4
        const val BIG_ROUND = 4.0
        const val BALL = 0.8
        const val STEP_X = 15.0
        const val STEP_Y = 6.0
        const val STEP_HEIGHT = 16.0
        const val STEP_LENGTH = 12.0
    }
}
