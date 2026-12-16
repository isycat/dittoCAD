package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.CrossingWalls
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SupportOutlines
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SupportOutlinesTest {
    private val top = assertNotNull(box(10.0, 10.0, 1.0, -Vec3.Z, "base").faceCalled(FaceName("base.top")))
    private val pipe = cylinder(3.0, 2.0, Frame(Vec3(5.0, 5.0, -1.0), Vec3.X, Vec3.Y), "pipe").faces.single { it.surface is Cylinder }

    private fun walls(x: Double, y: Double): List<Face> {
        val vertical = box(1.0, 10.0, 2.0, Vec3(x, 0.0, -1.0), "vertical")
        val horizontal = box(10.0, 1.0, 2.0, Vec3(0.0, y, -1.0), "horizontal")
        return listOf(
            assertNotNull(vertical.faceCalled(FaceName("vertical.side3"))),
            assertNotNull(horizontal.faceCalled(FaceName("horizontal.side0"))),
        )
    }

    private fun outlines(patch: Face, walls: List<Face>): SupportOutlines {
        val result = SupportOutlines.of(patch, walls, Tolerance.DEFAULT).orThrow()
        for ((face, regions) in result.regions) {
            for (region in regions) {
                assertTrue(region.area > 0.0)
                assertEquals(Containment.INSIDE, region.face.locate(region.inside, Tolerance.DEFAULT))
            }
            val uses = regions.flatMap { it.face.loops }.flatMap { it.coedges }
            for ((edge, sources) in result.crossings) {
                if (sources.none { it.patch === face || it.wall === face }) continue
                val pair = uses.filter { it.edge === edge }
                assertEquals(2, pair.size)
                assertEquals(setOf(true, false), pair.map { it.forward }.toSet())
                for (source in sources) {
                    assertSame(source.parent.curve, edge.curve)
                    assertTrue(edge.start >= source.parent.start && edge.end <= source.parent.end)
                }
            }
        }
        return result
    }

    @Test
    fun twoDiametersSplitTheDiscAndTheRestOfTheFaceIntoQuarters() {
        val cuts = outlines(top, walls(5.0, 5.0) + pipe)
        val areas = cuts.regions.getValue(top).map { it.area }.sorted()
        assertEquals(8, areas.size)
        val quarter = 9.0 * PI / 4
        areas.take(4).forEach { assertNear(quarter, it) }
        areas.drop(4).forEach { assertNear(25.0 - quarter, it) }
    }

    @Test
    fun tangentAndTransverseContactsAtTheSamePointKeepSixRegions() {
        val cuts = outlines(top, walls(2.0, 5.0) + pipe)
        val areas = cuts.regions.getValue(top).map { it.area }.sorted()
        assertEquals(6, areas.size)
        assertNear(100.0, areas.sum())
        assertNear(10.0, areas.first())
        assertNear(9.0 * PI / 2, areas[2])
    }

    @Test
    fun twoPlanesShareOneGeneratorOfTheCylinderInEitherOrder() {
        val sides = walls(3.2, 7.4) + top
        val orders = listOf(sides, sides.reversed()).map { faces ->
            val cuts = outlines(pipe, faces)
            val regions = cuts.regions.getValue(pipe)
            assertEquals(6, regions.size)
            assertNear(12.0 * PI, regions.sumOf { it.area })
            val shared = cuts.crossings.values.filter { it.size > 1 }
            assertEquals(2, shared.size)
            shared.map { sources -> sources.map { it.wall.name } }
        }
        assertEquals(orders.first(), orders.last())
    }

    @Test
    fun aClosedCutKeepsTheOriginalFourEdgesAndAnInsidePointOutsideTheHole() {
        val cuts = outlines(top, listOf(pipe))
        assertEquals(2, cuts.regions.getValue(top).size)
        top.edges.forEach { assertSame(it, cuts.rims.getValue(top)[it]) }
        val outer = cuts.regions.getValue(top).single { it.face.loops.size == 2 }
        assertNear(100.0 - 9.0 * PI, outer.area)
    }

    private fun patch(height: Double, angle: Double): Face {
        val x = Vec3(cos(angle), 0.0, sin(angle))
        val origin = Vec3(5.0, 5.0, height) - x * 20.0 - Vec3.Y * 20.0 - (x cross Vec3.Y)
        val solid = Solids.box(Vec3(40.0, 40.0, 1.0), "cap", Frame(origin, x, Vec3.Y)).orThrow()
        return assertNotNull(solid.faceCalled(FaceName("cap.top")))
    }

    private fun clipped(body: Body, patch: Face): Body {
        val seed = assertNotNull(body.faceCalled(FaceName("body.top")))
        val walls = seed.edges.flatMap(body::facesOn).distinct().filterNot { it === seed }
        val cuts = SupportOutlines.of(patch, walls, Tolerance.DEFAULT).orThrow()
        val cap = cuts.regions.getValue(patch).single { it.face.edges.all(cuts.crossings::containsKey) }.face
        val kept = walls.associateWith { wall ->
            cuts.regions.getValue(wall).single { region ->
                region.face.edges.any { it in wall.edges && it !in seed.edges }
            }.face
        }
        val named = Face(cap.surface, cap.forward, cap.loops, seed.name, seed.origins)
        return assertNotNull(
            with(CrossingWalls(body, seed, Tolerance.DEFAULT)) {
                join(
                    listOf(named),
                    emptyList(),
                    kept,
                    false,
                )
            },
        )
    }

    @Test
    fun anObliqueCapJoinsBothStraightAndRoundWalls() {
        val plane = patch(3.0, -0.05)
        val block = box(10.0, 10.0, 4.0, name = "body")
        val round = cylinder(3.0, 4.0, Frame(Vec3(5.0, 5.0, 0.0), Vec3.X, Vec3.Y), "body")
        assertNear(300.0, checkedProperties(clipped(block, plane)).volume)
        assertNear(27.0 * PI, checkedProperties(clipped(round, plane)).volume)
    }

    @Test
    fun aCapThroughTheExistingRimUsesTheOriginalEdges() {
        val block = box(10.0, 10.0, 4.0, name = "body")
        val made = clipped(block, patch(4.0, 0.0))
        val cap = FaceName("body.top")
        val original = assertNotNull(block.faceCalled(cap))
        assertEquals(original.edges.toSet(), assertNotNull(made.faceCalled(cap)).edges.toSet())
        assertNear(400.0, checkedProperties(made).volume)
    }

    @Test
    fun theSameLoopsAreTracedWithTenOrAThousandDistantBoxes() {
        val block = box(10.0, 10.0, 4.0, name = "body")
        val plane = patch(2.0, 0.1)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(block.faces + boxes)
            val before = BooleanWork.loops
            val made = clipped(body, plane)
            val traced = BooleanWork.loops - before
            assertSame(boxes.last(), made.faceCalled(boxes.last().name))
            assertTrue(traced > 0)
            traced
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun twoWallsOfOnePlaneWhoseLandingsOverlapLeaveTheOutlineOpen() {
        val near = assertNotNull(box(1.0, 6.0, 2.0, Vec3(3.0, 0.0, -1.0), "near").faceCalled(FaceName("near.side3")))
        val far = assertNotNull(box(1.0, 6.0, 2.0, Vec3(3.0, 4.0, -1.0), "far").faceCalled(FaceName("far.side3")))
        val refused = SupportOutlines.of(top, listOf(near, far), Tolerance.DEFAULT)
        assertEquals(FailureKind.OPEN_BOUNDARY, assertIs<Outcome.Failed>(refused).failure.kind)
    }
}
