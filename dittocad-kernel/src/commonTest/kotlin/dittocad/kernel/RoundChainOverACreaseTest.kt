package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A rib, a sector of a thick ring about x with the edge between its curved wall and one flat side rounded, standing on
 * a shoulder whose face is flat out past the wall and a cone below it, a web beside the rib: the round's end crosses
 * where the two meet. The small fillets all round the rib's foot are one fillet: the one over the round meets the one
 * along the cone in a mitre where the flat and the cone cross, and those along the cone are pipes rolled along curved
 * edges (a corner of the reference RC buggy file, which writes those as B-splines). Taken off, they leave the body built
 * without them; taken off with the round round the wall, as a move of the wall does, they leave the rib built sharp.
 */
class RoundChainOverACreaseTest {
    @Test
    fun theFilletsRoundTheRibsFootAreOneFillet() {
        val body = ribbed(small = true)
        val small = body.faces.filter { it.name.value.startsWith("small") }.map { it.name }.toSet()
        val rounds = Rounds.withSwept(body).filter { it.face in small }
        assertEquals(small, rounds.map { it.face }.toSet(), "every small fillet is a fillet")
        rounds.forEach { assertEquals(small, it.chain, "${it.face}'s chain") }
    }

    @Test
    fun takenOffTheyLeaveTheBodyBuiltWithoutThem() {
        val body = ribbed(small = true)
        val small = body.faces.filter { it.name.value.startsWith("small") }.map { it.name }.toSet()
        val sharp = Rounds.remove(body, setOf(small.first())).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(sharp).map { it.message }, "the check")
        assertEquals(emptyList(), sharp.faces.map { it.name }.filter { it in small }, "the small fillets left")
        assertNear(ribbed(small = false).properties.volume, sharp.properties.volume, 1e-9, "beside the body built without them:")
    }

    @Test
    fun theWallsFilletsComeOffWhole() {
        val body = ribbed(small = true)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        val sharp = Rounds.sharpAround(body, setOf(wall)).orThrow().body
        assertEquals(emptyList(), BodyCheck.findings(sharp).map { it.message }, "the check")
        val left = sharp.faces.map { it.name.value }.filter { it.startsWith("small") || it.startsWith("big") }
        assertEquals(emptyList(), left, "the fillets left")
        assertNear(ribbed(small = false, big = false).properties.volume, sharp.properties.volume, 1e-9, "beside the rib built sharp:")
    }

    @Test
    fun theWallsFilletsComeOffOnceForEveryMoveOfIt() {
        // Each step of a drag moves the wall from the body as it was: its fillets come off at the first, and that serves the rest.
        val body = ribbed(small = true)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        val readied = MoveWork.readied
        val first = Rounds.sharpAround(body, setOf(wall))
        assertSame(first, Rounds.sharpAround(body, setOf(wall)), "the body with the fillets off, asked again")
        assertEquals(1L, MoveWork.readied - readied, "bodies made with the fillets off")
    }

    @Test
    fun theRoundLaidAfterTheWebEndsAcrossTheCrease() {
        val sharp = ribbed(small = false, big = false)
        val rounded = Blends.fillet(sharp, listOf(bigEdge(sharp)), BIG, "big").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(rounded).map { it.message }, "the check")
        assertNear(ribbed(small = false).properties.volume, rounded.properties.volume, 1e-9, "beside the round laid before the web:")
    }

    @Test
    fun theWallsFilletsGoBackAsTheyWere() {
        val body = ribbed(small = true)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        val sharp = Rounds.sharpAround(body, setOf(wall))
        val back = Rounds.around(body, setOf(wall), sharp = sharp) { Outcome.Done(it) }.orThrow()
        assertEquals(emptyList(), BodyCheck.findings(back).map { it.message }, "the check")
        assertNear(body.properties.volume, back.properties.volume, 1e-9, "beside the body:")
    }

    /**
     * Moved out, the wall takes its round on over the crease; moved in, it stands within [SMALL] of the crease, and the
     * small fillets over the round meet in a mitre down to it that starts where they touch and parts at a shallow angle.
     */
    @Test
    fun theWallMovedTakesItsRoundAcrossTheCrease() {
        val body = ribbed(small = true)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        for (distance in listOf(0.2, -0.2)) {
            val moved = Shells.moveFace(body, wall, distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $distance: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the wall moved $distance: its faces")
            val afresh = ribbed(small = true, wall = WALL + distance).properties.volume
            assertNear(afresh, moved.properties.volume, 1e-9, "the wall moved $distance, beside one made so:")
        }
    }

    /**
     * A corner the round's edges reach is checked against where an edge goes as the face carrying it goes, fitted once
     * for each carrying of the faces beside the wall, its ends free: an edge that cannot follow its face so is not
     * tried again pinned at both ends to each point checked, nor on each body the move begins on its way.
     */
    @Test
    fun theWallMovedTriesACarriedEdgeItCannotFollowOnceForEachCarrying() {
        val body = ribbed(small = true)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        val (refused, carryings) = MoveWork.edgesRefused to MoveWork.neighboursCarried
        Shells.moveFace(body, wall, -0.2).orThrow()
        val (tried, carried) = MoveWork.edgesRefused - refused to MoveWork.neighboursCarried - carryings
        assertTrue(tried <= carried, "carried edges whose fit was refused: $tried, for $carried carryings of the faces beside")
    }

    /**
     * Each of the small fillets moved is the whole fillet at the radius whose arc's middle lies where the move takes it,
     * the pipes along the cone too: their chain is one fillet with the rounds over the big round, taken off and put back
     * whole, and none of its faces is offset on its own.
     */
    @Test
    fun eachSmallFilletMovedIsTheFilletAtAnotherRadius() {
        val body = ribbed(small = true)
        for (face in body.faces.filter { it.name.value.startsWith("small") }) {
            val round = assertNotNull(Rounds.roundOf(body, face.name), "${face.name} as a fillet")
            for (distance in listOf(SHIFT, -SHIFT)) {
                val what = "${face.name} moved $distance"
                val moved = Shells.moveFace(body, face.name, distance).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "$what: the check")
                assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "$what: its faces")
                val afresh = ribbed(small = true, radius = round.radiusMovedBy(distance)).properties.volume
                assertNear(afresh, moved.properties.volume, 1e-9, "$what, beside one made so:")
            }
        }
    }

    /** The line edge between the wall of radius [wall] and the side at [TO]. */
    private fun bigEdge(body: Body, wall: Double = WALL): Edge = body.edges.single { edge ->
        edge.curve is Line && ends(edge).all { abs(hypot(it.y, it.z) - wall) < 1e-9 && abs(atan2(it.z, it.y) - TO) < 1e-9 }
    }

    /**
     * The rib, its wall of radius [wall] and its wall's edge with the side at [TO] rounded [BIG] if [big], on the shoulder and web, its foot rounded
     * [radius] if [small].
     */
    private fun ribbed(small: Boolean, big: Boolean = true, wall: Double = WALL, radius: Double = SMALL): Body {
        val bare = sector(INNER..wall, 0.0..LONG, FROM..TO, "a")
        val rib = if (big) Blends.fillet(bare, listOf(bigEdge(bare, wall)), BIG, "big").orThrow() else bare
        val shoulder = sector(INNER - STEP..WALL + STEP, LONG..LONG + STEP, FROM - WIDER..TO + WIDER, "b")
        val body = Booleans.union(Booleans.union(rib, shoulder).orThrow(), web(FROM - WIDER..TO + WIDER)).orThrow()
        if (!small) return body
        val floor = body.faces.filter { it.name.value.startsWith("b.bottom") || it.surface is Cone }
        val ribFaces = body.faces.filter { it.name.value.startsWith("a.") || it.name.value.startsWith("big") }
        val foot = floor.flatMap { it.edges }.distinct().filter { edge -> ribFaces.any { edge in it.edges } }
        return Blends.fillet(body, foot, radius, "small").orThrow()
    }

    /** Under the shoulder's face, through the angles [turn], a cone from [CREASE] inside the wall's radius down past the rib's inside. */
    private fun web(turn: ClosedFloatingPointRange<Double>): Body {
        val (a0, a1) = turn.start to turn.endInclusive
        val top = Vec2(LONG, WALL - CREASE)
        val path = ProfileLoop.Path(
            top,
            listOf(Segment.LineTo(Vec2(LONG, INNER - 1.0)), Segment.LineTo(Vec2(LONG - RISE, INNER - 1.0)), Segment.LineTo(top)),
        )
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3(0.0, cos(a0), sin(a0)))
        return Solids.revolve(Profile(path), frame, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), a1 - a0, "c").orThrow()
    }

    private fun ends(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position)

    /** A sector of a ring about x, its radii [radii], over [along] in x, through the angles [turn]. */
    private fun sector(
        radii: ClosedFloatingPointRange<Double>,
        along: ClosedFloatingPointRange<Double>,
        turn: ClosedFloatingPointRange<Double>,
        name: String,
    ): Body {
        val (inner, outer) = radii.start to radii.endInclusive
        val (a0, a1) = turn.start to turn.endInclusive
        val at = { radius: Double, angle: Double -> Vec2(radius * cos(angle), radius * sin(angle)) }
        val path = ProfileLoop.Path(
            at(inner, a0),
            listOf(
                Segment.LineTo(at(outer, a0)),
                Segment.ArcTo(at(outer, a1), Vec2(0.0, 0.0), true),
                Segment.LineTo(at(inner, a1)),
                Segment.ArcTo(at(inner, a0), Vec2(0.0, 0.0), false),
            ),
        )
        val frame = Frame(Vec3(along.start, 0.0, 0.0), Vec3.Y, Vec3.Z)
        return Solids.extrude(Profile(path), frame, along.endInclusive - along.start, name).orThrow()
    }

    private companion object {
        const val WALL = 34.5
        const val INNER = 26.5
        const val LONG = 20.0
        const val STEP = 5.0
        const val BIG = 2.0
        const val SMALL = 0.5

        // How far a small fillet is moved.
        const val SHIFT = 0.05

        // How far the web rises from the shoulder's face, and how far inside the wall it starts.
        const val RISE = 2.0
        const val CREASE = 0.6
        const val FROM = -60.0 * PI / 180
        const val TO = -45.0 * PI / 180

        // How much further round the shoulder runs than the rib, each way, in radians.
        const val WIDER = 0.2
    }
}
