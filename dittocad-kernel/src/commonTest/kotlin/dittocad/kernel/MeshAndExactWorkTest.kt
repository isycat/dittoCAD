package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.exact.Conic
import dittocad.kernel.exact.ExactCylinder
import dittocad.kernel.exact.ExactVec
import dittocad.kernel.exact.Expansion
import dittocad.kernel.exact.Predicates
import dittocad.kernel.exact.RulingContact
import dittocad.kernel.exact.determinant
import dittocad.kernel.exact.kernelOfRankTwo
import dittocad.kernel.exact.pencilCubic
import dittocad.kernel.exact.quadric
import dittocad.kernel.exact.rank
import dittocad.kernel.exact.rulingContact
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.mesh.onto
import dittocad.kernel.mesh.placesOrdered
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.numbers.Rational
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Counted work and exactness tests for mesh patching, moved-mesh indexing, and exact geometric predicates:
 * - [movedTo] and [onto] make zero index scans when faces and edges stay in order and O(F + E) scans (not O(F² + E²)) when reordered.
 * - [RestPatch] rejects unrelated triangles outside the changed loops' bounding box before scanning segments.
 * - [Predicates], [Expansion], and [Conic] helpers produce bit-identical / algebraically exact answers.
 */
class MeshAndExactWorkTest {
    private val tessellator = Tessellator(CHORD)

    private fun prism(sides: Int): Body {
        val corners = (0 until sides).map { i ->
            val angle = 2.0 * PI * i / sides
            Vec2(PRISM_RADIUS * cos(angle), PRISM_RADIUS * sin(angle))
        }
        val segments = (1 until sides).map { Segment.LineTo(corners[it]) } + Segment.LineTo(corners[0])
        return Solids.extrude(Profile(ProfileLoop.Path(corners[0], segments)), Frame.WORLD, 10.0, "prism").orThrow()
    }

    private fun stripPlate(holes: Int): Body {
        val width = (holes + 1) * HOLE_STEP
        val corners = listOf(Vec2(0.0, 0.0), Vec2(width, 0.0), Vec2(width, STRIP_HEIGHT), Vec2(0.0, STRIP_HEIGHT))
        val outer = ProfileLoop.Path(corners[0], (1..3).map { Segment.LineTo(corners[it]) } + Segment.LineTo(corners[0]))
        val rounds = (0 until holes).map { ProfileLoop.Round(Vec2((it + 1) * HOLE_STEP, STRIP_HEIGHT / 2.0), HOLE_RADIUS) }
        return Solids.extrude(Profile(outer, rounds), Frame.WORLD, 10.0, "strip").orThrow()
    }

    @Test
    fun movedMeshDoesZeroScansInOrderAndLinearScansWhenReordered() {
        val move = Transform.translation(Vec3(3.0, -4.0, 5.0))
        val counts = listOf(SMALL_SIDES, LARGE_SIDES).map { sides ->
            val source = prism(sides)
            val moved = source.transformed(move)
            val mesh = tessellator.mesh(source).orThrow()

            val inOrderStart = MeshWork.movedIndexScans
            val direct = mesh.movedTo(moved, source, move)
            val inOrderScans = MeshWork.movedIndexScans - inOrderStart
            assertEquals(0L, inOrderScans, "in-order movedTo scans nothing for $sides sides")
            assertEquals(moved.faces, direct.faces.map { it.face })

            val reversed = BodyMesh(mesh.faces.reversed(), mesh.edges.reversed())
            val reorderedStart = MeshWork.movedIndexScans
            val mapped = reversed.onto(moved, source)
            val reorderedScans = MeshWork.movedIndexScans - reorderedStart
            assertEquals(moved.faces.reversed(), mapped.faces.map { it.face })
            assertEquals(moved.edges.reversed(), mapped.edges.map { it.edge })
            assertEquals(
                (source.faces.size + source.edges.size).toLong(),
                reorderedScans,
                "reordered onto indexes source once in O(F + E) for $sides sides",
            )
            reorderedScans
        }
        assertEquals((SMALL_SIDES + 2 + SMALL_SIDES * 3).toLong(), counts[0])
        assertEquals((LARGE_SIDES + 2 + LARGE_SIDES * 3).toLong(), counts[1])
    }

    @Test
    fun restPatchSegmentChecksStayLocalAsUnrelatedHolesGrow() {
        val checks = listOf(FEW_HOLES, MANY_HOLES).map { holes ->
            val body = stripPlate(holes)
            val holeWall = body.faces.filter { it.surface is Cylinder }.minBy { (it.surface as Cylinder).frame.origin.x }.name
            val before = tessellator.mesh(body).orThrow()
            val moved = Shells.moveFace(body, holeWall, -1.5).orThrow()
            val start = MeshWork.restSegmentChecks
            val patched = tessellator.mesh(moved, before).orThrow()
            val checked = MeshWork.restSegmentChecks - start
            val fresh = tessellator.mesh(moved).orThrow()
            assertEquals(fresh.faces.map { it.face.name }, patched.faces.map { it.face.name })
            fresh.faces.zip(patched.faces).forEach { (a, b) ->
                assertEquals(a.positions, b.positions, "$holes holes: ${a.face.name} positions")
                assertEquals(a.normals, b.normals, "$holes holes: ${a.face.name} normals")
                assertTrue(a.triangles.contentEquals(b.triangles), "$holes holes: ${a.face.name} triangles")
                assertFalse(b.passing, "$holes holes: ${a.face.name} at rest")
            }
            checked
        }
        val (few, many) = checks
        assertTrue(few > 0L, "rest patch exercised segment checks: $checks")
        assertEquals(few, many, "ten times the unrelated holes must not grow segment checks: $checks")
    }

    @Test
    fun predicatesAndExpansionsPreserveExactSigns() {
        val a3 = Vec3(0.0, 0.0, 0.0)
        val b3 = Vec3(1.0, 0.0, 0.0)
        val c3 = Vec3(0.0, 1.0, 0.0)
        assertEquals(1, Predicates.orient3d(a3, b3, c3, Vec3(0.0, 0.0, -1.0)))
        assertEquals(-1, Predicates.orient3d(a3, b3, c3, Vec3(0.0, 0.0, 1.0)))
        assertEquals(0, Predicates.orient3d(a3, b3, c3, Vec3(0.25, 0.25, 0.0)))

        val a2 = Vec2(0.0, 0.0)
        val b2 = Vec2(2.0, 0.0)
        val c2 = Vec2(0.0, 2.0)
        assertEquals(1, Predicates.inCircle(a2, b2, c2, Vec2(1.0, 1.0)))
        assertEquals(-1, Predicates.inCircle(a2, b2, c2, Vec2(3.0, 3.0)))
        assertEquals(0, Predicates.inCircle(a2, b2, c2, Vec2(2.0, 2.0)))

        val zero = Expansion.of(0.0)
        val three = Expansion.of(3.0)
        val six = Expansion.product(2.0, 3.0)
        assertEquals(0, zero.sign)
        assertEquals(0, (-zero).sign)
        assertEquals(0, (three * 0.0).sign)
        assertEquals(0, (zero * three).sign)
        assertEquals(0, (three * zero).sign)
        assertEquals(0, Expansion.product(0.0, 7.5).sign)
        assertEquals(1, (zero + three).sign)
        assertEquals(-1, (zero - three).sign)
        assertEquals(0, (six - (three + three)).sign)
        assertEquals(1, ((Expansion.product(1.0 + 1e-12, 1.0 + 1e-12)) - Expansion.of(1.0 + 2e-12)).sign)
    }

    @Test
    fun conicPencilCubicAndRankMatchDirectDeterminants() {
        fun r(n: Long, d: Long = 1L) = Rational.of(n, d)
        val a = Conic(r(2), r(3), r(-5), r(7), r(-11), r(13))
        val b = Conic(r(-1), r(4), r(6), r(-2), r(5), r(-3))
        val cubic = pencilCubic(a, b)
        listOf(r(0), r(1), r(-1), r(2), r(3, 2)).forEach { lambda ->
            val expected = determinant((a + b * lambda).rows)
            val evaluated = cubic[0] + lambda * (cubic[1] + lambda * (cubic[2] + lambda * cubic[3]))
            assertEquals(expected, evaluated, "det(a + $lambda b)")
        }

        val rankTwo = Conic(r(1), r(0), r(-1), r(0), r(0), r(0)).rows
        assertEquals(2, rank(rankTwo))
        val kernel = kernelOfRankTwo(rankTwo)
        assertEquals(Rational.ZERO, kernel.x)
        assertEquals(Rational.ZERO, kernel.y)
        assertTrue(kernel.z.signum != 0)

        val rankOne = Conic(r(1), r(2), r(4), r(0), r(0), r(0)).rows
        assertEquals(1, rank(rankOne))
        val rankZero = Conic(r(0), r(0), r(0), r(0), r(0), r(0)).rows
        assertEquals(0, rank(rankZero))

        val upright = ExactCylinder(ExactVec(r(0), r(0), r(0)), ExactVec(r(0), r(0), r(1)), r(25))
        val across = ExactCylinder(ExactVec(r(0), r(0), r(0)), ExactVec(r(1), r(0), r(0)), r(25))
        val touches = assertIs<RulingContact.Touches>(rulingContact(upright, across.quadric()))
        assertEquals(2, touches.touching.size)
    }

    @Test
    fun placesOrderedStartsEveryTriangleAtItsSmallestPlace() {
        val points = listOf(Vec2(2.0, 0.0), Vec2(0.0, 1.0), Vec2(1.0, 0.0), Vec2(0.0, 0.0))
        val corners = intArrayOf(0, 1, 2, 2, 3, 1)
        val ordered = placesOrdered(corners, points::get)
        assertEquals(listOf(3, 1, 2, 1, 2, 0), ordered.toList())
    }

    private companion object {
        const val CHORD = 0.05
        const val PRISM_RADIUS = 20.0
        const val SMALL_SIDES = 10
        const val LARGE_SIDES = 1_000
        const val HOLE_STEP = 10.0
        const val STRIP_HEIGHT = 20.0
        const val HOLE_RADIUS = 1.5
        const val FEW_HOLES = 10
        const val MANY_HOLES = 100
    }
}
