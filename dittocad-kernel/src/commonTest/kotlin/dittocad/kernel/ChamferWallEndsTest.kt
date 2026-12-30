package dittocad.kernel

import dittocad.kernel.blend.PlainWalls
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChamferWallEndsTest {
    private val radius = 3.0
    private val height = 4.0
    private val fit = Tolerance.DEFAULT
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

    private fun segment(major: Boolean): Body {
        val start = Vec2(radius, 0.0)
        val arc = Segment.ArcTo(Vec2(0.0, if (major) -radius else radius), Vec2(0.0, 0.0), true)
        val profile = Profile(ProfileLoop.Path(start, listOf(arc, Segment.LineTo(start))))
        return Solids.extrude(profile, frame, height, "part").orThrow()
    }

    private fun written(major: Boolean = false): Body {
        val stock = segment(major)
        val wall = stock.faces.single { it.surface is Cylinder }
        val written = radius + 0.00025
        val arc = conicArc(Vec3.ZERO, Vec3.X * written, Vec3.Y * written, 0.0, if (major) 1.5 * PI else PI / 2)
        val spline = BSplineSurface(
            arc.degree,
            1,
            arc.knots,
            listOf(0.0, 0.0, 1.0, 1.0),
            arc.points.map { listOf(it, it + Vec3.Z * height) },
            arc.weights?.map { listOf(it, it) },
        )
        val borders = wall.edges.associateWith { edge ->
            val curve = edge.curve.asSpline(edge.start, edge.end, fit.linear)
            Edge(curve, curve.from, curve.to, edge.startVertex, edge.endVertex)
        }
        return Body(
            stock.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> Coedge(borders[use.edge] ?: use.edge, use.forward) })
                }
                Face(if (face === wall) spline else face.surface, face.forward, loops, face.name)
            },
        )
    }

    @Test
    fun aWrittenCylinderMeetsTheEndsOfTheChordAndKeepsItsUnpickedBorders() {
        val part = written()
        val pick = part.edges.single { it.curve is Line && abs(it.midpoint.z - height) <= fit.linear }
        val wall = part.faces.single { it.surface !is Plane }
        fun reads(count: Int): Long {
            val boxes = List(count) { index ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame(Vec3.X * (20.0 + index * 2.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = carriedBody(part, emptyMap(), boxes.flatMap { it.faces })
            val held = fit.over(stock)
            val before = FaceReads.faces
            val walls = PlainWalls(stock, listOf(pick), 0.5, held)
            val made = walls.round
            val fitted = made.facesSince(stock).single()
            val restored = walls.written(made)
            val other = walls.cut { if (it === walls) null else it.round }
            val work = FaceReads.faces - before
            assertTrue(restored.facesSince(stock).isEmpty())
            val earlier = assertIs<Body>(other).facesSince(stock).single()
            assertTrue(earlier.surface != fitted.surface)
            val cylinder = assertIs<Cylinder>(fitted.surface)
            assertEquals(wall.edges, fitted.edges)
            assertEquals(wall.name, fitted.name)
            listOf(pick.startVertex, pick.endVertex).forEach { tip ->
                assertEquals(0.0, cylinder.signedDistance(tip.position), fit.linear)
            }
            assertTrue(made.fit <= stock.fit)
            assertTrue(BodyCheck.findingsSince(made, listOf(stock), held).isEmpty())
            return work
        }
        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1_000))
    }

    @Test
    fun aShallowJoinAtTheScaleOfTheChamferKeepsTheOriginalFit() {
        val stock = written(major = true)
        val pick = stock.edges.single { it.curve is Line && abs(it.midpoint.z - height) <= fit.linear }
        val held = fit.over(stock)
        val made = PlainWalls(stock, listOf(pick), held.linear, held).round
        val cylinder = assertIs<Cylinder>(made.facesSince(stock).single().surface)
        val tips = listOf(pick.startVertex, pick.endVertex)
        assertTrue(tips.any { abs(cylinder.signedDistance(it.position)) > fit.linear })
    }
}
