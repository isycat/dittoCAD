package dittocad.kernel

import dittocad.kernel.blend.BevelLine
import dittocad.kernel.blend.BevelPiece
import dittocad.kernel.blend.BevelPieceWork
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.PlainWalls
import dittocad.kernel.blend.PlainWallsWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SelfCrossing
import dittocad.kernel.blend.SelfCrossingWork
import dittocad.kernel.blend.facesAcrossTheBevel
import dittocad.kernel.blend.isPassedBy
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RefusedChamferPruneWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun plainWallsFastRejectsDoubleCurvedSplineAndSamplesPlanarSplineOnce() {
        val box = Solids.box(Vec3(4.0, 4.0, 4.0), "box").orThrow()
        val picked = box.edges.single { it.midpoint == Vec3(2.0, 0.0, 0.0) }
        val wall = box.faces.single { it.bounds.minX == 4.0 && it.bounds.maxX == 4.0 }
        val saddleFace = saddleWall(wall)
        val domed = carriedBody(box, mapOf(wall to listOf(saddleFace)), emptyList())
        val samplesBefore = PlainWallsWork.samples
        val round = PlainWalls(domed, listOf(picked), 0.5, fit, flat = false)
        val flat = PlainWalls(domed, listOf(picked), 0.5, fit, flat = true)
        assertEquals(0, round.count)
        assertEquals(0, flat.count)
        assertEquals(samplesBefore, PlainWallsWork.samples, "double-curved spline wall must be rejected before surface sampling")

        val flatPatch = BSplineSurface(
            degreeU = 1,
            degreeV = 1,
            knotsU = listOf(0.0, 0.0, 1.0, 1.0),
            knotsV = listOf(0.0, 0.0, 1.0, 1.0),
            net = listOf(
                listOf(Vec3(4.0, 0.0, 0.0), Vec3(4.0, 4.0, 0.0)),
                listOf(Vec3(4.0, 0.0, 4.0), Vec3(4.0, 4.0, 4.0)),
            ),
        )
        val planarSpline = carriedBody(
            box,
            mapOf(wall to listOf(Face(flatPatch, wall.forward, wall.loops, wall.name, wall.origins))),
            emptyList(),
        )
        val flatBefore = PlainWallsWork.samples
        val fittedFlat = PlainWalls(planarSpline, listOf(picked), 0.5, fit, flat = true)
        assertEquals(1, fittedFlat.count)
        assertEquals(flatBefore + 1L, PlainWallsWork.samples, "planar spline wall must be sampled once")
    }

    private fun saddleWall(wall: Face): Face {
        val bottom = wall.edges.single { it.startVertex.position.z == 0.0 && it.endVertex.position.z == 0.0 }
        val v00 = if (bottom.startVertex.position.y == 0.0) bottom.startVertex else bottom.endVertex
        val v01 = if (bottom.startVertex.position.y == 0.0) bottom.endVertex else bottom.startVertex
        val v10 = Vertex(Vec3(4.4, 0.0, 4.0))
        val v11 = Vertex(Vec3(3.6, 4.0, 4.0))
        val saddle = BSplineSurface(
            degreeU = 1,
            degreeV = 1,
            knotsU = listOf(0.0, 0.0, 1.0, 1.0),
            knotsV = listOf(0.0, 0.0, 1.0, 1.0),
            net = listOf(
                listOf(v00.position, v01.position),
                listOf(v10.position, v11.position),
            ),
        )
        fun segment(a: Vertex, b: Vertex): Edge {
            val d = b.position - a.position
            return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        }
        val loop = Loop(
            listOf(
                Coedge(bottom, bottom.startVertex === v00),
                Coedge(segment(v01, v11), true),
                Coedge(segment(v11, v10), true),
                Coedge(segment(v10, v00), true),
            ),
        )
        return Face(saddle, wall.forward, listOf(loop), wall.name, wall.origins)
    }

    @Test
    fun facesAcrossTheBevelSkipsFullRailFittingOnCurvedEdge() {
        val quarter = Solids.box(Vec3(10.0, 10.0, 4.0), "cut").orThrow()
        val cylinder = Solids.cylinder(8.0, 4.0, "cyl").orThrow()
        val sector = Booleans.intersect(cylinder, quarter, fit).orThrow()
        val arc = sector.edges.first { !it.isClosed && it.curve is Circle }
        val ask = ChamferAsk(sector, listOf(arc), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, arc, sector.facesOn(arc))

        val fitsBefore = BevelPieceWork.railFits
        val across = ctx.facesAcrossTheBevel()
        assertEquals(fitsBefore, BevelPieceWork.railFits, "facesAcrossTheBevel must evaluate only endpoints, not fit full spline rails")

        val rails = BevelPiece(ctx, arc.start, arc.end).rails
        assertTrue(BevelPieceWork.railFits > fitsBefore)
        val near = maxOf(fit.linear, sector.fit)
        val expected = listOf(arc.start to arc.startVertex, arc.end to arc.endVertex).flatMapTo(LinkedHashSet()) { (t, end) ->
            sector.facesAt[end].orEmpty().filter { face ->
                rails.any { rail ->
                    face.isPassedBy(rail.point(t), near)
                }
            }
        }
        assertEquals(expected, across)
    }

    @Test
    fun selfCrossingSkipsHermiteFitsOnPlanarAndWideCoaxialCircularEdgesAcrossScale() {
        val small = pruneWork(10)
        val large = pruneWork(1_000)
        assertEquals(0L, small)
        assertEquals(small, large)
    }

    private fun pruneWork(unrelatedCount: Int): Long {
        val quarter = Solids.box(Vec3(10.0, 10.0, 4.0), "cut").orThrow()
        val cylinder = Solids.cylinder(8.0, 4.0, "cyl").orThrow()
        val sector = Booleans.intersect(cylinder, quarter, fit).orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(25.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(sector.faces + extras.flatMap { it.faces })
        val arc = sector.edges.first { !it.isClosed && it.curve is Circle && it.end - it.start < PI }
        val ask = ChamferAsk(stock, listOf(arc), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, arc, stock.facesOn(arc))
        val line = assertNotNull(BevelLine.of(ctx))
        val fitsBefore = SelfCrossingWork.fits
        assertNull(SelfCrossing.of(line))
        val railsBefore = BevelPieceWork.railFits
        ctx.facesAcrossTheBevel()
        return (SelfCrossingWork.fits - fitsBefore) + (BevelPieceWork.railFits - railsBefore)
    }
}
