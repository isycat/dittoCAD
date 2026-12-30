package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DRAFT_FILLET_FACE
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.DraftOutline
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.filletsAmong
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DraftOutlineAndRetryWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun draftOutlineCutAwayScalesIndependentlyOfUnrelatedBoxesCrossingTargetPlane() {
        fun cutWork(count: Int, offsetY: Double): Pair<Double, Long> {
            val block = Solids.box(Vec3(10.0, 10.0, 8.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            val hole = Solids.box(Vec3(2.0, 2.0, 16.0), "hole", Frame(Vec3(6.0, offsetY + 4.0, -4.0), Vec3.X, Vec3.Y)).orThrow()
            val holed = Booleans.subtract(block, hole, fit).orThrow()
            val top = holed.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.9 }
            // Place unrelated boxes right across the target plane z = 8 so cutting body first would split all of them.
            val far = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 10.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 2.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = Body(holed.faces + far.flatMap { it.faces })
            val turn = PI / 60.0
            val flat = Plane(Frame.fromZ(Vec3(4.0, offsetY, 8.0), Vec3(-sin(turn), 0.0, cos(turn))))
            val beforePairs = BooleanWork.pairs
            val made = assertNotNull(DraftOutline(stock, top, fit).across(flat, true))
            val pairs = BooleanWork.pairs - beforePairs
            return MassProperties.taken(stock, made, holed.bounds) to pairs
        }
        val (taken10, pairs10) = cutWork(10, offsetY = 0.0)
        val (taken1000, pairs1000) = cutWork(1_000, offsetY = 50.0)
        assertEquals(taken10, taken1000, 1e-3)
        assertEquals(pairs10, pairs1000)
    }

    @Test
    fun draftRefusalOnFilletFaceSkipsSecondEditedOnAttempt() {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val uprights = block.edges.filter { e ->
            e.startVertex.position.x == e.endVertex.position.x && e.startVertex.position.y == e.endVertex.position.y
        }
        val round = Blends.fillet(block, uprights, 3.0, "fil", fit).orThrow()
        val filletFaces = round.faces.filter { it.name.value.startsWith("fil") }.mapTo(LinkedHashSet()) { it.name }
        // Make one unrelated bottom edge slightly loose so editedOn would retry if liftable returned true.
        val stray = fit.linear * 10.0
        val bottomFace = round.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z < -0.9 }
        val targetEdge = bottomFace.edges.first()
        val looseEdge = Edge(
            targetEdge.curve,
            targetEdge.start,
            targetEdge.end,
            Vertex(targetEdge.startVertex.position + Vec3(0.0, 0.0, stray)),
            targetEdge.endVertex,
        )
        val shiftedFaces = round.faces.map { face ->
            if (face.edges.any { it === targetEdge }) {
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { c -> if (c.edge === targetEdge) c.copy(edge = looseEdge) else c })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            } else {
                face
            }
        }
        val looseRound = Body(shiftedFaces)
        val neutral = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val exactBefore = MoveWork.begun
        val exactOut = Shells.draft(round, filletFaces, PI / 60.0, neutral, fit)
        val exactMoves = MoveWork.begun - exactBefore
        val looseBefore = MoveWork.begun
        val looseOut = Shells.draft(looseRound, filletFaces, PI / 60.0, neutral, fit)
        val looseMoves = MoveWork.begun - looseBefore
        assertIs<Outcome.Failed>(exactOut)
        assertIs<Outcome.Failed>(looseOut)
        assertEquals(DRAFT_FILLET_FACE, exactOut.failure.message)
        assertEquals(DRAFT_FILLET_FACE, looseOut.failure.message)
        assertTrue(exactMoves > 0)
        assertEquals(exactMoves, looseMoves)
    }

    @Test
    fun filletsAmongAndRuledDraftMoveWorkCleanly() {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block").orThrow()
        val topEdge = block.edges.first { e -> e.startVertex.position.z > 9.5 && e.endVertex.position.z > 9.5 }
        val round = Blends.fillet(block, listOf(topEdge), 1.5, "fil", fit).orThrow()
        val filletFace = round.faces.first { it.name.value.startsWith("fil") }
        val far = List(500) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(round.faces + far.flatMap { it.faces })
        assertEquals(listOf(filletFace.name), stock.filletsAmong(setOf(filletFace.name), fit))

        val spline = BSplineCurve(
            degree = 3,
            givenPoints = listOf(Vec3(0.0, 0.0, 0.0), Vec3(3.0, 1.5, 0.0), Vec3(7.0, 1.5, 0.0), Vec3(10.0, 0.0, 0.0)),
            givenKnots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        )
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.CurveTo(Vec2(10.0, 0.0), spline),
                    Segment.LineTo(Vec2(10.0, -6.0)),
                    Segment.LineTo(Vec2(0.0, -6.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val splineBlock = Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 8.0, "sp", fit).orThrow()
        val splineFace = splineBlock.faces.first { it.surface is BSplineSurface }
        val move = DraftMove(setOf(splineFace.name), PI / 36.0, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), fit)
        assertIs<BSplineSurface>(move.surfaceOf(splineFace))
    }
}
