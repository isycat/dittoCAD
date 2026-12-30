package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SurfaceMeetings
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.Unrounding
import dittocad.kernel.construct.closedIn
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClosureScopeTest {
    private val round = Cylinder(Frame.WORLD, 1.0)
    private val wall = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))
    private val fit = Tolerance.DEFAULT

    private fun quarter(sign: Double, z: Double): Body {
        val zero = Vec2(0.0, 0.0)
        val arc = Segment.ArcTo(Vec2(0.0, sign), zero, counterclockwise = true)
        val outline = ProfileLoop.Path(zero, listOf(Segment.LineTo(Vec2(sign, 0.0)), arc, Segment.LineTo(zero)))
        val frame = Frame(Vec3.Z * z, Vec3.X, Vec3.Y)
        val made = Solids.extrude(Profile(outline), frame, 1.0, "part$z").orThrow()
        return Body(
            made.faces.map { face ->
                when {
                    face.surface is Cylinder -> Face(round, true, face.loops, face.name)
                    face.surface is Plane && face.edges.all { abs(it.midpoint.y) <= fit.linear } ->
                        Face(wall, sign > 0.0, face.loops, face.name)
                    else -> face
                }
            },
        )
    }

    private fun others(count: Int) = (1..count).flatMap { i ->
        val at = Frame(Vec3.X * (10.0 + 3.0 * i), Vec3.X, Vec3.Z)
        val zero = Vec2(0.0, 0.0)
        val profile = Profile(ProfileLoop.Round(zero, 1.0), listOf(ProfileLoop.Round(zero, 0.5)))
        Solids.extrude(profile, at, 1.0, "ring$i").orThrow().faces.map { face ->
            if (face.surface is Plane && face.edges.all { abs(it.midpoint.y) <= fit.linear }) {
                Face(wall.copy(), false, face.loops, face.name)
            } else {
                face
            }
        }
    }

    @Test
    fun disconnectedPiecesKeepTheNearestCurveAndTheOrderOnATie() {
        val copy = quarter(-1.0, 6.0).faces.map { face ->
            if (face.surface === round) Face(round.copy(), face.forward, face.loops, face.name) else face
        }
        val first = quarter(1.0, 3.0)
        val local = quarter(-1.0, 0.0)
        val on = listOf(Plane(Frame.WORLD), wall, round)
        fun reads(count: Int): Long {
            val stock = Body(copy + first.faces + others(count))
            val made = carriedBody(stock, emptyMap(), local.faces)
            val cold = SurfaceMeetings(made, made.facesOf, fit, stock) { true }
            val full = SurfaceMeetings(made, made.facesOf, fit) { true }
            val points = listOf(Vec3.X, Vec3.ZERO, -Vec3.X)
            val expected = points.map { full.onTouching(on, it) }
            assertEquals(expected, points.map { cold.onTouching(on, it) })
            val before = FaceReads.faces
            val warm = carriedBody(stock, emptyMap(), local.faces)
            val search = SurfaceMeetings(warm, warm.facesOf, fit, stock) { true }
            val found = points.map { search.onTouching(on, it) }
            assertEquals(expected, found)
            assertEquals(1.0, assertNotNull(found[0]).x, fit.linear)
            assertEquals(1.0, assertNotNull(found[1]).x, fit.linear)
            assertEquals(-1.0, assertNotNull(found[2]).x, fit.linear)
            val kept = first.faces.single { it.surface === round }
            val replaced = Face(round.copy(), kept.forward, kept.loops, kept.name)
            val now = carriedBody(warm, mapOf(kept to listOf(replaced)), emptyList())
            val onlyLocal = SurfaceMeetings(now, now.facesOf, fit, warm) { true }
            assertEquals(-1.0, assertNotNull(onlyLocal.onTouching(on, Vec3.X)).x, fit.linear)
            return FaceReads.faces - before
        }
        assertEquals(reads(10), reads(1_000))
    }

    @Test
    fun closingRepeatedNamesKeepsTheSameConesInTheSameOrder() {
        fun taper(z: Double): Body {
            fun section(at: Double, radius: Double) = LoftSection.Planar(Profile.circle(radius), Frame(Vec3.Z * at, Vec3.X, Vec3.Y))
            return Solids.loft(listOf(section(z, 2.0), section(z + 1.0, 1.0)), "taper").orThrow()
        }
        val first = taper(0.0)
        val second = taper(3.0)
        val bottom = first.faces.single { it.surface is Plane && abs(it.edges.first().midpoint.z) <= fit.linear }
        val move = Unrounding(setOf(bottom.name), bottom.edges.toSet())
        val full = object : SurfaceMove by move {}
        fun reads(count: Int): Long {
            val stock = carriedBody(Body(first.faces + others(count)), emptyMap(), second.faces)
            val expected = full.closedIn(stock, fit).toList()
            assertEquals(2, expected.count { it.name == bottom.name })
            assertEquals(second.faces.single { it.surface is Cone }, expected.last())
            assertEquals(1, expected.count { it.surface is Cone })
            val before = FaceReads.faces
            assertEquals(expected, move.closedIn(stock, fit).toList())
            return FaceReads.faces - before
        }
        assertEquals(reads(10), reads(1_000))
    }

    @Test
    fun aBandAlreadyWithinToleranceStillClosesOnAnotherShell() {
        val zero = Vec2(0.0, 0.0)
        val profile = Profile(ProfileLoop.Round(zero, 2.0), listOf(ProfileLoop.Round(zero, 1.99)))
        val ring = Solids.extrude(profile, Frame.WORLD, 1.0, "ring").orThrow()
        val block = Solids.box(Vec3(1.0, 1.0, 1.0), "block", Frame(Vec3.X * 5.0, Vec3.X, Vec3.Y)).orThrow()
        val loose = fit.copy(linear = 0.02)
        assertTrue(BodyCheck.findings(ring).isEmpty())
        val findings = BodyCheck.findings(ring, loose)
        assertTrue(findings.isEmpty(), findings.toString())
        val move = Unrounding(emptySet(), emptySet())
        val made = setOf(block.edges.first())
        fun reads(count: Int): Long {
            val stock = carriedBody(Body(block.faces + others(count)), emptyMap(), ring.faces)
            val full = Resurfacing(stock, move, fit, rename = { it }, anew = made).meetsAsItDid()
            val closed = Resurfacing(stock, move, loose, rename = { it }, anew = made).meetsAsItDid()
            assertTrue(full)
            assertFalse(closed)
            val before = MoveWork.cornersRead
            assertEquals(full, Resurfacing(stock, move, fit, anew = made).meetsAsItDid())
            assertEquals(closed, Resurfacing(stock, move, loose, anew = made).meetsAsItDid())
            return MoveWork.cornersRead - before
        }
        assertEquals(reads(10), reads(1_000))
    }
}
