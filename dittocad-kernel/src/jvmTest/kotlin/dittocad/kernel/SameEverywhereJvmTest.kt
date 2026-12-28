package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Lofts
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.nearest
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The same request on the same solid turned, moved, mirrored and with its faces listed the other way round: it is made or
 * refused alike, and what it makes has as many faces and as much volume. What differs is counted per operation, and none may.
 */
class SameEverywhereJvmTest {
    private fun shortPin(): Body {
        val disk = cylinder(20.0, 10.0, Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y), "disk")
        val pin = cylinder(4.9, 12.0, Frame(Vec3(10.0, 0.0, 0.0), Vec3.Y, Vec3.Z), "pin")
        return Booleans.union(disk, pin).orThrow()
    }

    private fun pinWall(part: Body) = part.faces.single { (it.surface as? Cylinder)?.radius == 4.9 }.name

    @Test
    fun aShortPinRisesPastTheRimEverywhere() {
        val part = shortPin()
        checkMove(part, pinWall(part), 0.2, Tolerance.DEFAULT)
    }

    @Test
    fun aPinWithTwoLocalFramesKeepsBothHalvesPastTheRim() {
        fun half(out: Vec3, name: String): Body {
            val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(0.0, 4.9), Vec2(12.0, 4.9), Vec2(12.0, 0.0)))
            val frame = Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, out)
            return Solids.revolve(profile, frame, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), PI, name).orThrow()
        }
        val left = half(Vec3.Z, "left")
        val right = half(-Vec3.Z, "right")
        val pieces = (left.faces + right.faces).filter { it.surface is Cylinder }.map { it.name }.toSet()
        val pin = Booleans.apply(BooleanKind.UNION, left, right, Tolerance.DEFAULT, pieces).orThrow()
        val disk = cylinder(20.0, 10.0, Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y), "disk")
        val part = Booleans.apply(BooleanKind.UNION, disk, pin, Tolerance.DEFAULT, pieces).orThrow()
        val whole = shortPin()
        val expected = Shells.moveFace(whole, pinWall(whole), 0.2).orThrow()
        assertEquals(2, pieces.size)
        for (wall in pieces) {
            val made = Shells.moveFace(part, wall, 0.2).orThrow()
            assertTrue(pieces.all { made.facesCalled(it).isNotEmpty() })
            assertNear(checkedProperties(expected).volume, checkedProperties(made).volume)
            checkMove(part, wall, 0.2, Tolerance.DEFAULT)
        }
    }

    @Test
    fun onlyThePinFootDeterminesTheCut() {
        val part = shortPin()
        val wall = pinWall(part)
        fun work(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (-30.0 - 2.0 * i), "other$i") }
            val stock = Body(part.faces + others.flatMap { it.faces })
            val before = MoveWork.pinEdges
            val made = Shells.moveFace(stock, wall, 0.2).orThrow()
            assertTrue(made.facesCalled(wall).isNotEmpty())
            assertEquals(others.sumOf { it.faces.size } + 7, made.faces.size)
            return MoveWork.pinEdges - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }

    @Test
    fun aSplitConeMovesWithItsSeamsEverywhere() {
        val cone = splitCone()
        val fit = Tolerance(linear = 0.001)
        for (face in cone.faces.filter { it.surface is Cone }) {
            for (shift in listOf(fit.linear / 2, -fit.linear / 2)) {
                checkMove(cone, face.name, shift, fit)
            }
        }
    }

    @Test
    fun theRoundsOnAVaryingShoulderMeetInTheSamePlaceEverywhere() {
        for (outer in listOf(false, true)) {
            val part = varyingShoulder(outer)
            val pair = shoulderEdges(part)
            sameResult(
                Request("fillet", "curved outside $outer", part) { stock, place ->
                    val edges = pair.map { place.of(it, stock) }
                    Blends.fillet(stock, if (place.listed) edges.reversed() else edges, 0.5, "fillet")
                },
            )
        }
    }

    fun checkMove(part: Body, face: FaceName, distance: Double, fit: Tolerance) {
        sameResult(Request("move", "$face by $distance", part) { stock, _ -> Shells.moveFace(stock, face, distance, fit) })
    }

    private fun sameResult(asked: Request) {
        fun result(place: Place): Body {
            val part = place.of(asked.on)
            val made = asked.make(part, place).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(part), Tolerance.DEFAULT), "${asked.what} ${place.name}")
            return made.transformed(place.by.inverse())
        }
        val original = result(Place("original", Transform.IDENTITY))
        val turn = Place("40 degrees", Transform.rotation(Vec3(1.0, 2.0, -3.0), 40 * PI / 180))
        for (place in PLACES + turn + FAR.last()) {
            val said = "${asked.what} ${place.name}"
            val returned = result(place)
            assertEquals(emptyList(), Promises.same(original, returned, said), said)
            assertEquals(original.edges.size, returned.edges.size, said)
            assertEquals(original.vertices.size, returned.vertices.size, said)
            checkBoundary(original, returned, said)
            checkBoundary(returned, original, said)
        }
    }

    private fun Body.ring(edge: Edge): Circle? =
        if (edge.isClosed && edgesEnding(edge.startVertex).size == 1) edge.curve as? Circle else null

    private fun Body.corners() = vertices.mapNotNull { vertex ->
        vertex.position.takeUnless { edgesEnding(vertex).singleOrNull()?.let { ring(it) } != null }
    }

    private fun checkBoundary(from: Body, to: Body, said: String) {
        // An isolated full circle can start anywhere on its rim.
        val rings = to.edges.mapNotNull { to.ring(it) }
        val expected = from.edges.mapNotNull { from.ring(it) }
        assertEquals(expected.size, rings.size, said)
        for (circle in expected) {
            assertTrue(
                rings.any { other ->
                    circle.frame.origin.distanceTo(other.frame.origin) <= Tolerance.DEFAULT.linear &&
                        abs(circle.radius - other.radius) <= Tolerance.DEFAULT.linear &&
                        (circle.frame.z cross other.frame.z).length <= Tolerance.DEFAULT.angular
                },
                "$said circle differs at ${circle.frame.origin}",
            )
        }
        val points = to.corners()
        val tree = BoxTree(points.map { Aabb(it, it) })
        for (point in from.corners()) {
            val closest = checkNotNull(tree.nearest(point) { points[it].distanceTo(point) })
            val gap = points[closest].distanceTo(point)
            assertTrue(gap <= Tolerance.DEFAULT.linear, "$said vertex differs by $gap")
        }
        val named = to.faces.groupBy(Face::name)
        for (face in from.faces) {
            val others = named.getValue(face.name)
            for (edge in face.edges) {
                val gap = others.minOf { abs(it.surface.signedDistance(edge.midpoint)) }
                assertTrue(gap <= maxOf(from.fit, to.fit, Tolerance.DEFAULT.linear), "$said ${face.name} differs by $gap")
            }
        }
    }

    @Test
    fun blendsAreTheSameEverywhere() = assertEquals(mapOf(), differing(::blends))

    @Test
    fun editsOfFilletsAreTheSameEverywhere() = assertEquals(mapOf(), differing(::filletEdits))

    @Test
    fun editsOfFilletsThatTouchAreTheSameFarAway() = assertEquals(mapOf(), differing(::filletEdits, listOf("flatted shaft"), FAR))

    @Test
    fun editsOfFacesAreTheSameEverywhere() = assertEquals(mapOf(), differing(::faceEdits))

    @Test
    fun copiesThatTouchAreTheSameEverywhere() = assertEquals(mapOf(), differing(::copies))

    @Test
    fun loftsAreTheSameEverywhere() = assertEquals(
        emptyList(),
        LOFTS.flatMap { (what, sections) ->
            val at = { by: Transform ->
                Lofts.loft(
                    sections.map { (profile, frame) ->
                        LoftSection.Planar(profile, frame.transformed(by))
                    },
                    "l",
                ).orNull()
            }
            val here = at(Transform.IDENTITY)
            PLACES.filterNot { it.listed }.flatMap { place ->
                Promises.same(here, at(place.by), "$what ${place.name}") + listOfNotNull("$what is refused".takeIf { here == null })
            }
        },
    )

    /** Where a solid is placed: brought there by [by], its faces and the start of each loop [listed] another way. */
    private class Place(val name: String, val by: Transform, val listed: Boolean = false) {
        /** [body] there, made of its faces anew: it holds nothing of where it stood. */
        fun of(body: Body): Body {
            val faces = body.transformed(by).faces
            val turned = { loop: Loop -> Loop(loop.coedges.drop(1) + loop.coedges.take(1)) }
            return Body(
                (if (listed) faces.reversed() else faces).map { face ->
                    Face(face.surface, face.forward, if (listed) face.loops.map(turned) else face.loops, face.name, face.origins)
                },
            )
        }

        /** The edge of [there] that [edge] became. */
        fun of(edge: Edge, there: Body): Edge {
            val (middle, start, end) = listOf(edge.midpoint, edge.startVertex.position, edge.endVertex.position).map(by::point)
            return there.edges.minBy { other ->
                val (from, to) = other.startVertex.position to other.endVertex.position
                other.midpoint.distanceTo(middle) +
                    min(from.distanceTo(start) + to.distanceTo(end), from.distanceTo(end) + to.distanceTo(start))
            }
        }
    }

    /** One request, made of the solid [on] at a place. */
    private class Request(val operation: String, val what: String, val on: Body, val make: (Body, Place) -> Outcome<Body>)

    private fun differing(
        requests: (Body) -> List<Request>,
        solids: List<String> = SOLIDS,
        places: List<Place> = PLACES,
    ): Map<String, Int> = solids.flatMap { name ->
        requests(PromisedSolids.all.getValue(name)).filter { asked ->
            val here = Place("here", Transform.IDENTITY).let { asked.make(it.of(asked.on), it) }.orNull()
            places.any { place ->
                val there = asked.make(place.of(asked.on), place).orNull()
                Promises.same(here, there, "${asked.what} ${place.name}").isNotEmpty()
            }
        }
    }.groupingBy { it.operation }.eachCount()

    private fun blends(body: Body): List<Request> = PromisedSolids.picks(body).flatMap { (pick, edges) ->
        listOf(0.9, 2.5).flatMap { size ->
            listOf(
                Request("fillet", "$pick by $size", body) { on, at -> Blends.fillet(on, edges.map { at.of(it, on) }, size, "f") },
                Request("chamfer", "$pick by $size", body) { on, at -> Blends.chamfer(on, edges.map { at.of(it, on) }, size, "c") },
            )
        }
    }

    private fun filletEdits(body: Body): List<Request> = PromisedSolids.picks(body).flatMap { (pick, edges) ->
        val made = Blends.fillet(body, edges, 1.2, "f").orNull() ?: return@flatMap emptyList()
        val own = body.faces.mapTo(HashSet(), Face::name)
        val rounds = made.faces.filter { it.name !in own && it.surface !is Plane }.mapTo(LinkedHashSet(), Face::name)
        if (rounds.isEmpty()) return@flatMap emptyList()
        listOf(
            Request("resize", pick, made) { on, _ -> Rounds.resize(on, rounds, 1.7) },
            Request("take off", pick, made) { on, _ -> Rounds.remove(on, rounds) },
        )
    }

    private fun faceEdits(body: Body): List<Request> = body.faces.flatMap { face ->
        listOf(
            Request("pull in", "${face.name}", body) { on, _ -> Shells.moveFace(on, face.name, -1.0) },
            Request("pull out", "${face.name}", body) { on, _ -> Shells.moveFace(on, face.name, 1.0) },
            Request("delete", "${face.name}", body) { on, _ -> Heals.deleteFaces(on, setOf(face.name)) },
            Request("shell", "${face.name}", body) { on, _ -> Shells.shell(on, 0.7, setOf(face.name), "s") },
            Request("cut", "${face.name}", body) { on, at ->
                val tool = cylinder(3.0, 60.0).transformed(Transform.translation(face.edges.first().midpoint - Vec3.Z * 30.0))
                Booleans.subtract(
                    on,
                    Body(
                        at.of(tool).faces.map {
                            Face(it.surface, it.forward, it.loops, FaceName("t.${it.name.value}"), it.origins)
                        },
                    ),
                )
            },
        )
    }

    /** [body] with its mirror image and with a copy of itself, each touching it along its widest side: a round one along a line. */
    private fun copies(body: Body): List<Request> {
        val beside = body.bounds.max.x
        return listOf(
            Request("mirror", "in its side", body) { on, at ->
                joined(on, at, Transform.reflection(Vec3(beside, 0.0, 0.0), Vec3.X))
            },
            Request("pattern", "apart by its width", body) { on, at ->
                joined(on, at, Transform.translation(Vec3(body.bounds.size.x, 0.0, 0.0)))
            },
        )
    }

    /** [on], brought there by [at], with the copy of itself that [to] places where it came from. */
    private fun joined(on: Body, at: Place, to: Transform): Outcome<Body> {
        val copy = on.transformed(at.by.inverse()).transformed(to).transformed(at.by)
        return Booleans.union(
            on,
            Body(
                copy.faces.map {
                    Face(it.surface, it.forward, it.loops, FaceName("copy.${it.name.value}"), it.origins)
                },
            ),
        )
    }

    private companion object {
        /** Sections that start in different places, one between two corners of the next at best. */
        val LOFTS = listOf(
            "a circle to a rectangle" to listOf(Profile.circle(6.0) to level(0.0), Profile.rectangle(20.0, 14.0) to level(20.0, -10.0)),
            "a rectangle to a circle" to listOf(Profile.rectangle(20.0, 14.0) to level(0.0, -10.0), Profile.circle(6.0) to level(20.0)),
            "a square to one turned an eighth" to
                listOf(middleSquare(20.0) to level(0.0), middleSquare(14.0) to level(20.0, turn = PI / 4)),
            "circles" to listOf(10.0 to 0.0, 14.0 to 12.0, 8.0 to 26.0).map { (radius, z) -> Profile.circle(radius) to level(z) },
        )

        fun middleSquare(side: Double) = Profile.rectangle(side, side, Vec2(-side / 2, -side / 2))

        fun level(z: Double, x: Double = 0.0, turn: Double = 0.0) =
            Frame(Vec3(x, 0.0, z), Vec3(cos(turn), sin(turn), 0.0), Vec3(-sin(turn), cos(turn), 0.0))

        val SOLIDS = listOf("block", "corner cut out", "step", "groove", "pocket", "flatted shaft", "stepped shaft")
        val PLACES = listOf(
            Place("turned", Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized())),
            Place("1 m away", Transform.translation(Vec3(700.3, -500.1, 509.7))),
            Place("mirrored", Transform.reflection(Vec3(3.0, -2.0, 5.0), Vec3(1.0, 2.0, 2.0).normalized())),
            Place("listed the other way", Transform.IDENTITY, listed = true),
        )
        val FAR = listOf(1.0, 10.0, 100.0).map { Place("$it m away", Transform.translation(Vec3(700.3, -500.1, 509.7) * it)) }
    }
}
