package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.ExtrusionRoles
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.calledAsBefore
import dittocad.kernel.construct.draftPlaneOrigin
import dittocad.kernel.construct.draftToolName
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftCutRefitTest {
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("stock.top")
    private val names = setOf(top)
    private val neutral = Frame.fromZ(Vec3(0.0, -1.0, 0.0), Vec3.Y)
    private val block = Solids.box(Vec3(6.0, 5.0, 4.0), "stock").orThrow()
    private val at = Frame(Vec3(2.0, -1.0, 2.0), Vec3.X, Vec3.Y)
    private val tunnel = Solids.box(Vec3(2.0, 7.0, 1.95), "tunnel", at).orThrow()
    private val stock = Booleans.subtract(block, tunnel).orThrow()
    private val face = checkNotNull(stock.faceCalled(top))

    // Below the roof of the tunnel the cutting plane meets the stock in two separate rectangles.
    private fun cut(slope: Double, tool: String = draftToolName(face)): Body {
        val move = DraftMove(names, atan(slope), neutral, fit)
        val plane = move.surfaceOf(face) as Plane
        val cutter = checkNotNull(halfSpaceBox(plane, !move.forwardOf(face), stock.bounds to stock.bounds.size.length, tool, fit))
        return Booleans.intersect(stock, cutter, fit).orThrow()
    }

    @Test
    fun onlyTheCutFacesOfThisPlaneCanFollowIt() {
        val first = cut(0.1)
        assertTrue(first.facesAnswering(top).isEmpty())
        assertEquals(2, first.facesAnswering(draftPlaneOrigin(face)).size)
        val refit = assertNotNull(FaceRefit.draft(stock, first, names, atan(0.1), neutral, fit))
        assertNull(FaceRefit.draft(stock, cut(0.1, "other"), names, atan(0.1), neutral, fit))
        assertNull(FaceRefit.draft(stock, first, names, atan(0.2), neutral, fit))
        assertFalse(refit.agrees(atan(0.2), cut(0.2, "other")))
        assertFalse(refit.agrees(atan(0.2), block))
    }

    @Test
    fun changingOneOfTwoPiecesAtProofCannotHideBehindTheSameAreaAndVolume() {
        val first = cut(0.1)
        val second = cut(0.12)
        val angle = atan(0.1)
        val draft = assertNotNull(FaceRefit.draft(stock, first, names, angle, neutral, fit))
        val piece = second.facesAnswering(origin).first()
        val impostor = Face(piece.surface, piece.forward, piece.loops, piece.name, piece.origins + FaceName("elsewhere"))
        val changed = carriedBody(second, mapOf(piece to listOf(impostor)), emptyList())
        assertFalse(draft.agrees(atan(0.12), changed))
    }

    private val shared = FaceName("wall")
    private val origin = draftPlaneOrigin(face)

    private fun cutBlock(angle: Double): Body {
        val source = checkNotNull(block.faceCalled(top))
        val move = DraftMove(names, angle, neutral, fit)
        val plane = move.surfaceOf(source) as Plane
        val box = block.bounds to block.bounds.size.length
        val cutter = checkNotNull(halfSpaceBox(plane, !move.forwardOf(source), box, draftToolName(source), fit))
        return Booleans.intersect(block, cutter, fit).orThrow().calledAsBefore(block, source, plane, fit)
    }

    // One half-space tool can supply the drafted plane and two opposite stops.
    private fun stopped(slope: Double, extra: Set<FaceName> = emptySet()): Body {
        val made = cutBlock(atan(slope))
        val cap = checkNotNull(made.faceCalled(top))
        val sides = made.facesBeside(cap).filter { wall ->
            val normal = (wall.surface as Plane).frame.z
            abs(normal dot Vec3.X) > fit.angular
        }
        assertEquals(2, sides.size)
        val replacements = sides.associateWith { wall ->
            listOf(Face(wall.surface, wall.forward, wall.loops, shared, setOf(origin) + extra))
        }
        return carriedBody(made, replacements, emptyList())
    }

    @Test
    fun oppositeStopsWithOneNameNeedTheSameOriginsOnBothEdits() {
        val first = stopped(0.1)
        assertEquals(3, first.facesAnswering(origin).size)
        val draft = assertNotNull(FaceRefit.draft(block, first, names, atan(0.1), neutral, fit))
        assertFalse(draft.agrees(atan(0.15), stopped(0.15, setOf(FaceName("elsewhere")))))
        assertNull(FaceRefit.draft(block, first, names, atan(0.15), neutral, fit))
    }

    @Test
    fun twoCurvedStopsCannotShareTheSameCuttingSide() {
        val drilled = listOf(1.0, 5.0).fold(block) { plate, x ->
            val at = Frame(Vec3(x, 2.0, -1.0), Vec3.X, Vec3.Y)
            val bit = Solids.cylinder(0.5, 6.0, "drill$x", at).orThrow()
            Booleans.subtract(plate, bit).orThrow()
        }
        val cap = checkNotNull(drilled.faceCalled(top))
        val tool = draftToolName(cap)
        val angle = atan(0.1)
        val move = DraftMove(names, angle, neutral, fit)
        val plane = move.surfaceOf(cap) as Plane
        val box = drilled.bounds to drilled.bounds.size.length
        val cutter = checkNotNull(halfSpaceBox(plane, !move.forwardOf(cap), box, tool, fit))
        val made = Booleans.intersect(drilled, cutter, fit).orThrow().calledAsBefore(drilled, cap, plane, fit)
        val stops = made.facesBeside(checkNotNull(made.faceCalled(top))).filter { it.surface is Cylinder }
        assertEquals(2, stops.size)
        fun withSides(first: Int, second: Int): Body {
            val replacements = stops.zip(listOf(first, second)).associate { (wall, piece) ->
                val origin = FaceName("$tool.${ExtrusionRoles.side(0, piece)}")
                wall to listOf(Face(wall.surface, wall.forward, wall.loops, wall.name, wall.origins + origin))
            }
            return carriedBody(made, replacements, emptyList())
        }
        assertNotNull(FaceRefit.draft(drilled, withSides(0, 1), names, angle, neutral, fit))
        assertNull(FaceRefit.draft(drilled, withSides(0, 0), names, angle, neutral, fit))
        assertNull(FaceRefit.draft(drilled, withSides(1, 1), names, angle, neutral, fit))
    }

    @Test
    fun theTwoDraftedPiecesFollowThePlaneWithoutReadingOtherSolids() = checkWork(stock) { cut(it) }

    @Test
    fun aRestoredCapMovesBetweenStopsWithoutReadingOtherSolids() = checkWork(block) { stopped(it) }

    // The cutting plane reaches an inner tunnel wall that did not touch the old roof.
    private fun pastRoof(slope: Double, keepOrigin: Boolean = true): Body {
        val made = cut(slope)
        val old = checkNotNull(stock.faceCalled(FaceName("tunnel.side1")))
        assertFalse(old in stock.facesBeside(face))
        val wall = made.facesAnswering(old.name).single()
        assertEquals(old.surface, wall.surface)
        val origins = if (keepOrigin) setOf(origin, old.name) else setOf(origin)
        val stopped = Face(wall.surface, wall.forward, wall.loops, FaceName("stop"), origins)
        return carriedBody(made, mapOf(wall to listOf(stopped)), emptyList())
    }

    @Test
    fun aStopBeyondTheRoofMustStillAnswerToTheOriginalWall() {
        val first = atan(0.1)
        assertNull(FaceRefit.draft(stock, pastRoof(0.1, false), names, first, neutral, fit))
        val refit = assertNotNull(FaceRefit.draft(stock, pastRoof(0.1), names, first, neutral, fit))
        assertFalse(refit.agrees(atan(0.15), pastRoof(0.15, false)))
    }

    @Test
    fun aCutReachingTheTunnelReadsOnlyItsOwnStops() = checkWork(stock) { pastRoof(it) }

    private fun wallCut(slope: Double, swap: Boolean = false): Body {
        val made = stopped(slope)
        val cap = checkNotNull(block.faceCalled(top))
        val stops = made.facesCalled(shared)
        val roles = stops.map { stop ->
            val plane = stop.surface as Plane
            val rim = cap.edges.single { edge ->
                abs(plane.signedDistance(edge.startVertex.position)) <= fit.linear &&
                    abs(plane.signedDistance(edge.endVertex.position)) <= fit.linear
            }
            val wall = block.facesOn(rim).single { it !== cap }
            FaceName(wall.name.value + ".wall.bottom")
        }
        val placed = if (swap) roles.reversed() else roles
        val changes = stops.zip(placed).associate { (wall, name) ->
            wall to listOf(Face(wall.surface, wall.forward, wall.loops, name))
        }
        return carriedBody(made, changes, emptyList())
    }

    @Test
    fun eachHalfSpaceMustStillStopAtItsOwnPlane() {
        val first = atan(0.1)
        assertNull(FaceRefit.draft(block, wallCut(0.1, swap = true), names, first, neutral, fit))
        val refit = assertNotNull(FaceRefit.draft(block, wallCut(0.1), names, first, neutral, fit))
        assertFalse(refit.agrees(atan(0.15), wallCut(0.15, swap = true)))
    }

    @Test
    fun aHalfSpaceKeepsItsOwnStopsWithoutReadingOtherSolids() = checkWork(block) { wallCut(it) }

    @Test
    fun aStepOverARoundStaysSquareToTheOriginalFace() {
        val rim = Blends.edgesBetween(block, top, FaceName("stock.side1"))
        val rounded = Blends.fillet(block, rim, 0.5, "round").orThrow()
        val roof = checkNotNull(rounded.faceCalled(top))
        val round = rounded.facesBeside(roof).single { it.surface is Cylinder }
        val lift = Frame.fromZ(neutral.origin, -Vec3.Y)
        fun step(slope: Double): Body {
            val result = checkNotNull(DraftBoolean.draftedOrNull(rounded, top, atan(slope), lift, fit, setOf(round.name)))
            val cap = checkNotNull(result.faceCalled(top))
            val wall = result.facesBeside(cap).single { side ->
                val plane = side.surface as? Plane
                plane != null && abs(plane.frame.z dot Vec3.X) > fit.angular &&
                    result.facesBeside(side).any { it.name == round.name }
            }
            val stop = Face(wall.surface, wall.forward, wall.loops, shared, setOf(origin))
            return carriedBody(result, mapOf(wall to listOf(stop)), emptyList())
        }
        checkWork(rounded, lift, ::step)
    }

    // The pillar passes through the swept box in the notch of the plate.
    private class Notched(val stock: Body, val pillar: Body) {
        val both = Body(stock.faces + pillar.faces)
    }

    private fun notched(): Notched {
        val slot = Solids.box(Vec3(4.0, 3.0, 6.0), "slot", Frame(Vec3(3.0, 1.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val bit = Solids.cylinder(0.5, 6.0, "drill", Frame(Vec3(1.0, 2.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val plate = Booleans.subtract(Booleans.subtract(block, slot).orThrow(), bit).orThrow()
        val pillar = Solids.box(Vec3(1.0, 1.0, 3.0), "post", Frame(Vec3(4.0, 2.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        return Notched(plate, pillar)
    }

    private fun Notched.draft(slope: Double, swap: Boolean = false): Body {
        val cap = checkNotNull(stock.faceCalled(top))
        val move = DraftMove(names, atan(slope), neutral, fit)
        val plane = move.surfaceOf(cap) as Plane
        val box = stock.bounds to stock.bounds.size.length
        val cutter = checkNotNull(halfSpaceBox(plane, !move.forwardOf(cap), box, draftToolName(cap), fit))
        val made = Booleans.intersect(stock, cutter, fit).orThrow().calledAsBefore(stock, cap, plane, fit)
        val rim = cap.loops.flatMap { it.coedges }
        val sides = rim.mapIndexedNotNull { i, use ->
            val old = stock.facesOn(use.edge).single { it !== cap }
            if (old.surface !is Plane) return@mapIndexedNotNull null
            val side = checkNotNull(made.faceCalled(old.name))
            val role = if (swap) (i + 1) % rim.size else i
            val name = FaceName(top.value + ".prism.side" + role)
            side to listOf(Face(side.surface, side.forward, side.loops, name))
        }.toMap()
        return carriedBody(made, sides, pillar.faces)
    }

    @Test
    fun aPillarOutsideThePrismDoesNotStopTheDraft() {
        val part = notched()
        checkWork(part.both) { part.draft(it) }
    }

    @Test
    fun aPrismWallMustMatchItsSourceEdge() {
        val part = notched()
        val wrong = part.draft(0.1, swap = true)
        assertNull(FaceRefit.draft(part.both, wrong, names, atan(0.1), neutral, fit))
        val refit = assertNotNull(FaceRefit.draft(part.both, part.draft(0.1), names, atan(0.1), neutral, fit))
        assertFalse(refit.agrees(atan(0.15), part.draft(0.15, swap = true)))
    }

    @Test
    fun thePlateCannotMoveThroughACavityUnderItsTrim() {
        val part = notched()
        val at = Frame(Vec3(1.0, 0.3, 3.74), Vec3.X, Vec3.Y)
        val void = Solids.box(Vec3(1.0, 0.1, 0.01), "void", at).orThrow()
        val hollow = Notched(Booleans.subtract(part.stock, void).orThrow(), part.pillar)
        val first = hollow.draft(0.1)
        val refit = assertNotNull(FaceRefit.draft(hollow.both, first, names, atan(0.1), neutral, fit))
        assertTrue(refit.agrees(atan(0.15), hollow.draft(0.15)))
        assertNull(refit.at(atan(0.2)))
    }

    @Test
    fun onlyAForwardStepOnOneWallWithTheOriginalAxisCanReplaceTheSecondCut() {
        val angle = atan(0.1)
        val first = cutBlock(angle)
        val draft = assertIs<FaceRefit>(FaceRefit.draft(block, first, names, angle, neutral, fit))
        assertNotNull(draft.at(angle / 2))
        assertNull(draft.second(angle / 2))
        assertNull(draft.second(angle))
        val across = Frame.fromZ(neutral.origin, Vec3.X)
        assertNull(FaceRefit.draft(block, first, names, angle, across, fit))
        val split = assertIs<FaceRefit>(FaceRefit.draft(stock, cut(0.1), names, angle, neutral, fit))
        assertTrue(split.agrees(atan(0.12), cut(0.12)))
        assertNull(split.second(atan(0.12)))
    }

    @Test
    fun theSecondStepAndEveryLaterPreviewMatchTheCutWithoutReadingOtherSolids() {
        val angle = atan(0.1)
        val next = listOf(1.01, 1.02, 1.03, 1.1, 1.5).map { angle * it }
        val counts = listOf(10, 1_000).map { count ->
            val other = boxes(count)
            val from = Body(block.faces + other)
            fun whole(value: Double) = carriedBody(from, block.faces.associateWith { emptyList() }, cutBlock(value).faces)
            val first = whole(angle)
            val expected = next.map(::whole)
            val start = work()
            val draft = assertIs<FaceRefit>(FaceRefit.draft(from, first, names, angle, neutral, fit))
            val shown = next.mapIndexed { i, value -> assertNotNull(if (i == 0) draft.second(value) else draft.at(value)) }
            val delta = work().zip(start, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(0L, delta.last())
            shown.forEachIndexed { i, preview ->
                val full = expected[i]
                assertTrue(draft.agrees(next[i], full))
                assertSame(other.last(), preview.faceCalled(other.last().name))
                assertEquals(full.properties.volume, preview.properties.volume, fit.linear)
                assertEquals(full.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
            }
            delta
        }
        assertEquals(counts.first(), counts.last())
    }

    private fun boxes(count: Int) = (1..count).flatMap { index ->
        val origin = Frame(Vec3(10.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
        Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", origin).orThrow().faces
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs)

    private fun checkWork(before: Body, frame: Frame = neutral, cutAt: (Double) -> Body) {
        val counts = listOf(10, 1_000).map { count ->
            val other = boxes(count)
            val from = Body(before.faces + other)
            fun whole(slope: Double) = carriedBody(from, before.faces.associateWith { emptyList() }, cutAt(slope).faces)
            val first = whole(0.1)
            val second = whole(0.15)
            val wide = atan(0.1) * 1.5
            val enlarged = whole(tan(wide))
            val third = whole(0.2)
            val start = work()
            val draft = assertNotNull(FaceRefit.draft(from, first, names, atan(0.1), frame, fit))
            assertTrue(draft.agrees(atan(0.15), second))
            val passing = assertNotNull(draft.at(wide))
            val preview = assertNotNull(draft.at(atan(0.2)))
            val delta = work().zip(start, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(0L, delta.last())
            assertSame(other.last(), preview.faceCalled(other.last().name))
            assertEquals(enlarged.properties.volume, passing.properties.volume, fit.linear)
            assertEquals(enlarged.faces.map { it.name to it.origins }, passing.faces.map { it.name to it.origins })
            assertEquals(third.properties.volume, preview.properties.volume, fit.linear)
            assertEquals(third.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
            delta
        }
        assertEquals(counts.first(), counts.last())
    }
}
