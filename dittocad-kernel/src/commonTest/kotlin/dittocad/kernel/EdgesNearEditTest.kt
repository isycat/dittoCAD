package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CUTTER_FOLD_MESSAGE
import dittocad.kernel.blend.MORE_THAN_ONE_RIM
import dittocad.kernel.blend.NOTCHES
import dittocad.kernel.blend.RUNS_ON_UNBLENDED
import dittocad.kernel.blend.UNEQUAL_CORNER
import dittocad.kernel.blend.isOfLooseEdges
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.DRAFT_FILLET_FACE
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.MEETS_ANEW
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.UNMET_CORNER
import dittocad.kernel.construct.isOfLooseDraftEdges
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgesNearEditWork
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.laidBeside
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.startOfMoving
import dittocad.kernel.topology.withEdgesOnTheirFaces
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How far a file's edge or corner lies off its faces here: a hundred times the model's resolution, well within the loosest fit. */
private const val OFF = 1e-5

/** How near a laid edge or a corner put where its faces meet lies to them: the rounding of a double at this size. */
private const val ROUNDING = 1e-12

private const val POINTS = 60
private const val SLOPE = 0.3
private const val RADIUS = 10.0
private const val HEIGHT = 40.0

/** The side and height of each step of the tower. */
private const val STEP = 10.0

private const val PULL = 2.0

/**
 * A file's edges and corners that lie off their own faces by less than the loosest fit, as most of a file's loose
 * edges do, are laid on the faces where an edit changes a face near them: each on the curve its two faces meet in, each
 * corner where its faces meet, so the edit is worked on a solid that is exact there. Opening the file lays none of
 * them, the solid itself stays as it was read, and so does whatever lies away from the edit.
 */
class EdgesNearEditTest {
    private fun withEdges(body: Body, edges: Map<Edge, Edge>): Body = Body(
        body.faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { use -> edges[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
            Face(face.surface, face.forward, loops, face.name, face.origins)
        },
    )

    /** [body] with its corner [corner] written off its faces by [off] each way, and the straight edges there with it. */
    private fun cornerOff(body: Body, corner: Vertex, off: Double = OFF): Body {
        val moved = Vertex(corner.position + Vec3(off, -off, off))
        return withEdges(
            body,
            body.edges.filter { it.startVertex === corner || it.endVertex === corner }.associateWith { edge ->
                val (from, to) = listOf(edge.startVertex, edge.endVertex).map { if (it === corner) moved else it }
                val line = Line(from.position, (to.position - from.position).normalized())
                Edge(line, 0.0, line.parameter(to.position), from, to)
            },
        )
    }

    /** Three boxes on one another, each smaller than the one below, so the top one's faces are two faces away from the lowest's. */
    private val tower: Body = (2 downTo 0).map { step ->
        val side = STEP * (step + 1)
        val at = Frame.WORLD.copy(origin = Vec3(-side / 2, -side / 2, STEP * (2 - step)))
        Solids.box(Vec3(side, side, STEP), "step$step", at).orThrow()
    }.reduce { sum, next -> Booleans.union(sum, next).orThrow() }

    private fun Body.at(z: Double): Vertex = vertices.first { it.position.z == z }

    /** The face on the tower's top. */
    private fun Body.top(): Face = faces.maxBy { face -> face.edges.minOf { it.startVertex.position.z } }

    /** The tower with a corner at its top and a corner at its foot written off their faces. */
    private val loose: Body = tower.let { cornerOff(it, it.at(3 * STEP), OFF / 10) }.let { cornerOff(it, it.at(0.0)) }

    private val top = tower.top().name

    @Test
    fun anEditLaysTheEdgesNearItAndLeavesTheRestAsTheFileWroteThem() {
        assertSame(loose, loose.withEdgesOnTheirFaces(Tolerance.DEFAULT), "opening the file leaves edges this near as written")
        val foot = loose.vertices.filter { it.position.z < STEP / 2 }

        val moved = Shells.moveFace(loose, top, PULL).orThrow()

        val kept = moved.vertices.filter { it.position.z < STEP / 2 }
        assertEquals(foot.toSet(), kept.toSet(), "the corners at the foot are the ones the file wrote")
        assertTrue(loose.faces.any { it.name != top && it in moved.faces }, "a face away from the edit is the same face")
        val off = moved.edges.filter { it.startVertex.position.z > 2 * STEP + STEP / 2 }.maxOf { edge ->
            moved.facesOn(edge).maxOf { abs(it.surface.signedDistance(edge.startVertex.position)) }
        }
        assertTrue(off <= ROUNDING, "the corners of the moved face lie on their faces, $off mm off")
        val uses = moved.faces.flatMap { face -> face.loops.flatMap { it.coedges } }.groupingBy { it.edge }.eachCount()
        assertTrue(uses.values.all { it == 2 }, "every edge is still shared by two faces")
        assertTrue(BodyCheck.findingsSince(moved, listOf(loose), Tolerance.DEFAULT).isEmpty(), "the edit adds no finding")
    }

    @Test
    fun anEditIsWorkedOnAtTheAccuracyKeptNearIt() {
        val near = loose.laidBeside(listOf(loose.top()), Tolerance.DEFAULT)
        assertTrue(Tolerance.DEFAULT.over(loose).linear > OFF, "the solid is worked on as loosely as its foot")
        assertEquals(Tolerance.DEFAULT.linear, near.tolerance.over(near.body).linear, "the top at the model's resolution")
        val wrong = cornerOff(tower, tower.at(0.0), 2 * LOOSEST_FIT)
        val finest = Tolerance.DEFAULT.copy(beside = LOOSEST_FIT / 2)
        assertEquals(finest, finest.over(wrong), "nor is one worked on more loosely for what lies near the edit")
    }

    /** What [loose] is made into by [edit], a move of its top face, told which solid each try is made of. */
    private fun edited(edit: (Body) -> Outcome<Body>): Pair<Body, List<Boolean>> {
        val asWritten = ArrayList<Boolean>()
        val made = loose.editedOn(listOf(loose.top()), Tolerance.DEFAULT) { near ->
            asWritten += near.body === loose
            edit(near.body)
        }
        return made.orThrow() to asWritten
    }

    private fun Body.pulled(): Outcome<Body> = Shells.moveFace(this, top, PULL, Tolerance.DEFAULT.copy(beside = OFF))

    @Test
    fun anEditMadeWellOfTheEdgesAsWrittenLaysNone() {
        val well = tower.pulled()
        val (made, tries) = edited { well }
        assertEquals(listOf(true), tries, "it is made once, of the solid as written")
        assertSame(loose, loose.startOfMoving(top, made), "and started from it")
    }

    @Test
    fun anEditRefusedAsWrittenIsMadeOfTheEdgesLaid() {
        val refused = outcomeOf<Body> { fail(FailureKind.INVALID_INPUT, "not as written") }
        val (made, tries) = edited { if (it === loose) refused else it.pulled() }
        assertEquals(listOf(true, false), tries)
        val start = loose.startOfMoving(top, made)
        assertSame(loose.laidBeside(listOf(loose.top()), Tolerance.DEFAULT).body, start, "what is kept of it is kept of the solid as laid")
        val left = made.faces.filter { it in start.faces }
        assertTrue(left.any { it !in loose.faces }, "whose faces the edit left have the laid edges")
    }

    /** With no edge near it to lay, the file's loose ones all being there no looser than elsewhere, a second try is the first again. */
    @Test
    fun anEditRefusedWhereNoEdgeCanBeLaidIsMadeOnce() {
        val solid = cornerOff(tower, tower.at(3 * STEP), 2 * LOOSEST_FIT)
        val foot = solid.vertices.first { it.position.z == 0.0 }
        val touched = solid.facesAt.getValue(foot)
        assertSame(solid, solid.laidBeside(touched, Tolerance.DEFAULT).body, "no edge beside the foot is loose")
        var tries = 0
        val refused = solid.editedOn(touched, Tolerance.DEFAULT) {
            tries++
            outcomeOf<Body> { fail(FailureKind.INVALID_INPUT, "refused") }
        }
        assertIs<Outcome.Failed>(refused)
        assertEquals(1, tries)
    }

    /** A blend too large, or one that ends where its edge runs on, is refused as surely of the edges laid. */
    @Test
    fun aBlendRefusedForItsShapeIsMadeOnceAndOneWhoseCornerMissesTwice() {
        val triesAt = { kind: FailureKind, message: String ->
            var tries = 0
            loose.editedOn(listOf(loose.top()), Tolerance.DEFAULT, Failure::isOfLooseEdges) {
                tries++
                outcomeOf<Body> { fail(kind, message) }
            }
            tries
        }
        assertEquals(1, triesAt(FailureKind.INVALID_INPUT, "too large"))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, RUNS_ON_UNBLENDED))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, "the radius of the edge $NOTCHES"))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, UNEQUAL_CORNER))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, MORE_THAN_ONE_RIM))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, CUTTER_FOLD_MESSAGE))
        assertEquals(2, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER))
    }

    /** A draft refused for its input, shape, fillet face, or changed topology is made once; an unmet corner still retries. */
    @Test
    fun aDraftRefusedForItsShapeIsMadeOnceAndOneWhoseCornerMissesTwice() {
        val triesAt = { kind: FailureKind, message: String ->
            var tries = 0
            loose.editedOn(listOf(loose.top()), Tolerance.DEFAULT, Failure::isOfLooseDraftEdges) {
                tries++
                outcomeOf<Body> { fail(kind, message) }
            }
            tries
        }
        assertEquals(1, triesAt(FailureKind.INVALID_INPUT, "a face that lies along the neutral plane"))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, DRAFT_FILLET_FACE))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, DraftShapes.IN_PIECES))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, DraftShapes.AT_A_WALL))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, DraftShapes.PART_LEFT))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, MEETS_ANEW))
        assertEquals(1, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, "$MEETS_ANEW: where two faces' offsets meet near an edge was not found"))
        assertEquals(2, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER))
        assertEquals(2, triesAt(FailureKind.UNSUPPORTED_GEOMETRY, "where two faces' offsets meet near an edge was not found"))
    }

    /**
     * A refused draft whose refusal cannot be lifted by laying loose edges lays no edges on a loose solid, doing the
     * same work (zero laid-edge touches) with 10 and 1,000 unrelated remote boxes.
     */
    @Test
    fun aRefusedDraftLaysNoEdgesAcrossSmallAndLargeDocuments() {
        val edgesTouchedFor = { remoteCount: Int ->
            val looseBox = Solids.box(Vec3(STEP, STEP, STEP), "loose", Frame.WORLD).orThrow()
                .let { cornerOff(it, it.at(STEP), OFF) }
            val remotes = (1..remoteCount).map { i ->
                Solids.box(
                    Vec3(STEP / 2, STEP / 2, STEP / 2),
                    "remote$i",
                    Frame.WORLD.copy(origin = Vec3(STEP * (i + 2), 0.0, 0.0)),
                ).orThrow()
            }
            val body = Body(looseBox.faces + remotes.flatMap(Body::faces))
            val before = EdgesNearEditWork.edgesTouched
            val refused = Shells.draft(body, setOf(FaceName("loose.top")), 0.05, Frame.WORLD, Tolerance.DEFAULT)
            assertIs<Outcome.Failed>(refused)
            EdgesNearEditWork.edgesTouched - before
        }
        assertEquals(0L, edgesTouchedFor(10))
        assertEquals(0L, edgesTouchedFor(1000))
    }

    /** A body with one edge beyond [LOOSEST_FIT] and a second loose within it, beside a clean remote face. */
    private fun looseBodyWithHeldFitAndCleanFace(): Pair<Body, Face> {
        val looseBox = Solids.box(Vec3(STEP, STEP, STEP), "loose", Frame.WORLD).orThrow()
            .let { cornerOff(it, it.at(0.0), 2 * LOOSEST_FIT) }
            .let { cornerOff(it, it.at(STEP), OFF) }
        val clean = Solids.box(Vec3(STEP / 2, STEP / 2, STEP / 2), "clean", Frame.WORLD.copy(origin = Vec3(STEP * 3, 0.0, 0.0))).orThrow()
        val body = Body(looseBox.faces + clean.faces)
        return body to body.faceNamed(FaceName("clean.top"))!!
    }

    /**
     * An edit on a loose body starts with the edges as written (meeting at [Body.heldFit]), so an edit that needs that
     * meeting tolerance across faces beyond the immediate neighbours succeeds on the first try.
     */
    @Test
    fun anEditThatNeedsAsWrittenMeetingToleranceSucceedsOnFirstTry() {
        val (body, cleanTop) = looseBodyWithHeldFitAndCleanFace()
        var tries = 0
        val made = body.editedOn(listOf(cleanTop), Tolerance.DEFAULT) { near ->
            tries++
            if (near.tolerance.meeting(near.body).linear >= OFF) {
                Outcome.Done(near.body)
            } else {
                outcomeOf { fail(FailureKind.UNSUPPORTED_GEOMETRY, "tighter meeting tolerance refused") }
            }
        }
        assertIs<Outcome.Done<Body>>(made)
        assertEquals(1, tries)
    }

    /**
     * When the first try reads a meeting tolerance looser than the near edges' stray and is refused, the second try still
     * runs at the tighter local meeting tolerance even when no edge near the edit was laid.
     */
    @Test
    fun anEditRefusedAfterReadingLooserMeetingToleranceRetriesAtLocalFit() {
        val (body, cleanTop) = looseBodyWithHeldFitAndCleanFace()
        assertSame(body, body.laidBeside(listOf(cleanTop), Tolerance.DEFAULT).body, "no edge beside cleanTop is loose")
        var tries = 0
        val made = body.editedOn(listOf(cleanTop), Tolerance.DEFAULT) { near ->
            tries++
            if (near.tolerance.meeting(near.body).linear < OFF) {
                Outcome.Done(near.body)
            } else {
                outcomeOf { fail(FailureKind.UNSUPPORTED_GEOMETRY, "as-written meeting tolerance refused") }
            }
        }
        assertIs<Outcome.Done<Body>>(made)
        assertEquals(2, tries)
    }

    /**
     * On a body whose fit exceeds [LOOSEST_FIT] because of a distant edge while the edited face has no loose edge
     * beside it, laying edges changes nothing and the edit is tried once, however many remote faces the body holds.
     */
    @Test
    fun anEditOnAFineRegionOfALooseBodyWithNoNearEdgeToLayIsMadeOnce() {
        val countTries = { remoteCount: Int ->
            val looseBox = Solids.box(Vec3(STEP, STEP, STEP), "loose", Frame.WORLD).orThrow()
                .let { cornerOff(it, it.at(0.0), 2 * LOOSEST_FIT) }
            val remotes = (1..remoteCount).map { i ->
                Solids.box(
                    Vec3(STEP / 2, STEP / 2, STEP / 2),
                    "remote$i",
                    Frame.WORLD.copy(origin = Vec3(STEP * (i + 2), 0.0, 0.0)),
                ).orThrow()
            }
            val body = Body(looseBox.faces + remotes.flatMap(Body::faces))
            val untouched = body.faceNamed(FaceName("remote1.top"))!!
            assertSame(body, body.laidBeside(listOf(untouched), Tolerance.DEFAULT).body, "no edge beside remote1 is loose")
            var tries = 0
            val refused = body.editedOn(listOf(untouched), Tolerance.DEFAULT) {
                tries++
                outcomeOf<Body> { fail(FailureKind.INVALID_INPUT, "refused") }
            }
            assertIs<Outcome.Failed>(refused)
            tries
        }
        assertEquals(1, countTries(10))
        assertEquals(1, countTries(1000))
    }

    @Test
    fun surfaceIntersectionCacheIgnoresBesideTolerance() {
        intersect(plane, cone, Tolerance.DEFAULT, region)
        val (meetings, cells) = TracingWork.meetings to TracingWork.cells
        val repeated = intersect(plane, cone, Tolerance.DEFAULT.copy(beside = OFF), region)
        assertIs<SurfaceIntersection.Curves>(repeated)
        assertEquals(meetings, TracingWork.meetings, "same surfaces and linear tolerance hit the intersection cache")
        assertEquals(cells, TracingWork.cells, "no extra cells are traced when only beside differs")
    }

    @Test
    fun anEditThatComesOutAsLooseAsTheFileIsMadeOfTheEdgesLaidWhereThatIsBetter() {
        // As written the corner at the top is carried off its faces with the face; laid, it lies on them.
        val carried = tower.pulled().orThrow().let { cornerOff(it, it.at(3 * STEP + PULL), 2 * LOOSEST_FIT) }
        val (made, tries) = edited { if (it === loose) Outcome.Done(carried) else it.pulled() }
        assertEquals(listOf(true, false), tries)
        assertTrue(made !== carried, "the edges made of the solid laid lie nearer")
        val cut = Blends.chamfer(tower, listOf(tower.top().edges.first()), 1.0, "cut")
        val (kept, _) = edited { if (it === loose) Outcome.Done(carried) else cut }
        assertSame(carried, kept, "a solid that closes with more faces and no fewer creases is not better made")
        val near = tower.pulled().orThrow().let { cornerOff(it, it.at(3 * STEP + PULL)) }
        assertEquals(listOf(true), edited { Outcome.Done(near) }.second, "one whose edges lie this near is made once")
    }

    @Test
    fun aDragsNextStepLaysNothingAgain() {
        val faces = listOf(loose.top())
        assertSame(loose.laidBeside(faces, Tolerance.DEFAULT), loose.laidBeside(faces, Tolerance.DEFAULT))
    }

    @Test
    fun aSolidWithEdgesLaidKeepsWhatWasReadOfItsOtherFaces() {
        val near = loose.laidBeside(listOf(loose.top()), Tolerance.DEFAULT)
        val gone = assertNotNull(near.body.descent, "the laid solid is told as made from the one read").gone
        assertEquals(loose.faces.filterNot { it in near.body.faces }.toSet(), gone, "with the faces whose edges were laid alone")
        assertTrue(gone.size < loose.faces.size / 2, "${gone.size} of ${loose.faces.size} faces hold an edge that was laid")
        val read = Rounds.withSwept(near.body, Tolerance.DEFAULT)
        assertSame(read, Rounds.withSwept(near.body, near.tolerance), "its fillets are read once, whether an edit asks or not")
    }

    @Test
    fun aSolidThatNeedsNoneIsWorkedOnAsItIs() {
        assertSame(tower, tower.laidBeside(tower.faces, Tolerance.DEFAULT).body)
        val edge = loose.top().edges.first()
        assertSame(loose, Blends.chamfer(loose, listOf(edge), 0.0, "none").orThrow(), "an edit that changes nothing changes no edge")
    }

    @Test
    fun aCornerWrittenOffItsFacesIsPutWhereTheyMeet() {
        val box = Solids.box(Vec3(10.0, 20.0, 30.0), "box").orThrow()
        val corner = box.vertices.first()
        val loose = cornerOff(box, corner)
        assertTrue(loose.fit > Tolerance.DEFAULT.linear && loose.fit < LOOSEST_FIT, "the corner's edges stray ${loose.fit} mm")

        val laid = loose.let { it.laidBeside(it.faces, Tolerance.DEFAULT).body }

        assertTrue(laid.fit <= ROUNDING, "every edge lies on its faces and ends at its vertices, ${laid.fit} mm off")
        val nearest = laid.vertices.minOf { it.position.distanceTo(corner.position) }
        assertTrue(nearest <= ROUNDING, "the corner is where its three faces meet, $nearest mm off")
        assertTrue(laid.edges.all { it.curve is Line }, "a straight edge is laid on a straight edge")
        assertTrue(BodyCheck.findings(laid).isEmpty(), "the solid passes its check at the model's resolution")
        val (volume, wanted) = laid.properties.volume to box.properties.volume
        assertTrue(abs(volume - wanted) <= wanted * ROUNDING, "it holds $volume, as the box holds $wanted")
    }

    @Test
    fun aRimWrittenTooWideIsLaidOnTheCircleItsFacesMeetIn() {
        val cylinder = Solids.cylinder(RADIUS, HEIGHT, "post").orThrow()
        val rim = cylinder.edges.single { edge -> (edge.curve as? Circle)?.let { it.frame.origin.z == HEIGHT } == true }
        val wide = Circle((rim.curve as Circle).frame, RADIUS + OFF)
        val loose = withEdges(cylinder, mapOf(rim to Edge(wide, rim.start, rim.end, rim.startVertex, rim.endVertex)))
        assertTrue(loose.fit >= OFF / 2 && loose.fit < LOOSEST_FIT, "the rim strays ${loose.fit} mm")

        val laid = loose.let { it.laidBeside(it.faces, Tolerance.DEFAULT).body }

        val top = laid.edges.single { edge -> (edge.curve as? Circle)?.let { it.frame.origin.z == HEIGHT } == true }
        val circle = assertIs<Circle>(top.curve)
        assertTrue(abs(circle.radius - RADIUS) <= ROUNDING, "the rim is the circle of radius $RADIUS, not ${circle.radius}")
        assertTrue(laid.fit <= ROUNDING, "it lies on both faces, ${laid.fit} mm off")
    }

    /** A plane that cuts a cone nearly along its axis, in a hyperbola, which has no closed form here and is traced. */
    private val cone = Cone(Frame.WORLD, 10.0, SLOPE)
    private val plane = Plane(Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-0.1, 0.0, 1.0) * (1 / sqrt(1.01))))
    private val region = Aabb(Vec3(4.0, -6.0, -6.0), Vec3(16.0, 6.0, 6.0))
    private val branch =
        (intersect(plane, cone, Tolerance.DEFAULT, region) as SurfaceIntersection.Curves).curves.first() as IntersectionCurve

    /** The plane and the cone as two faces that share the one edge [edge], as a file writes an edge between them. */
    private fun between(edge: Edge) = Body(
        listOf(
            Face(plane, true, listOf(Loop(listOf(Coedge(edge, true)))), FaceName("plane")),
            Face(cone, true, listOf(Loop(listOf(Coedge(edge, false)))), FaceName("cone")),
        ),
    )

    @Test
    fun aFittedEdgeWithinTheLoosestFitIsFollowedOnceAlongItsOwnLength() {
        val (from, to) = branch.knots.last() * 0.1 to branch.knots.last() * 0.4
        val points = (0 until POINTS).map { branch.point(from + (to - from) * it / (POINTS - 1)) + plane.frame.z * OFF }
        val knots = List(4) { 0.0 } + (1 until POINTS - 3).map { it.toDouble() } + List(4) { (POINTS - 3).toDouble() }
        val fitted = BSplineCurve(3, knots, points)
        val body = between(Edge(fitted, fitted.from, fitted.to, Vertex(fitted.point(fitted.from)), Vertex(fitted.point(fitted.to))))
        assertTrue(body.fit > Tolerance.DEFAULT.linear && body.fit < LOOSEST_FIT, "the fit strays ${body.fit} mm")
        val (followed, covered) = TracingWork.followed to RegionTraces.covered

        val laid = body.let { it.laidBeside(it.faces, Tolerance.DEFAULT).body }

        assertEquals(1L, TracingWork.followed - followed, "branches followed for one edge")
        assertEquals(0L, RegionTraces.covered - covered, "regions covered in cells")
        val edge = laid.edges.single()
        assertIs<IntersectionCurve>(edge.curve, "the edge is laid on the branch it stands for")
        assertTrue(laid.fit <= Tolerance.DEFAULT.linear, "it lies on both faces, ${laid.fit} mm off")
        val ends = listOf(edge.startVertex, edge.endVertex).map(Vertex::position)
            .maxOf { maxOf(abs(plane.signedDistance(it)), abs(cone.signedDistance(it))) }
        assertTrue(ends <= ROUNDING, "its vertices lie where the two faces meet, $ends mm off")
    }

    @Test
    fun aCircleWrittenForACurveOfNoClosedFormStaysTheCircle() {
        val (from, to) = branch.knots.last() * 0.2 to branch.knots.last() * 0.22
        val (p, q, r) = listOf(from, (from + to) / 2, to).map(branch::point)
        // The circle through three points of the branch, as a writer stands a short stretch of a hyperbola in by an arc.
        val (a, b) = (q - p) to (r - p)
        val normal = (a cross b)
        val centre = p + ((normal cross a) * (b dot b) + (b cross normal) * (a dot a)) / (2 * (normal dot normal))
        val x = (p - centre).normalized()
        val arc = Circle(Frame(centre, x, normal.normalized() cross x), (p - centre).length)
        val body = between(Edge(arc, arc.parameter(p), arc.parameter(r), Vertex(p), Vertex(r)))
        assertTrue(body.fit > Tolerance.DEFAULT.linear && body.fit < LOOSEST_FIT, "the arc strays ${body.fit} mm")

        val laid = body.let { it.laidBeside(it.faces, Tolerance.DEFAULT).body }

        assertSame(body, laid, "an arc is not laid on a traced curve")
    }
}
