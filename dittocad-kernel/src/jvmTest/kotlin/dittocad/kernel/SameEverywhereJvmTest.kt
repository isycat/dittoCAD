package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Lofts
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The same request on the same solid turned, moved, mirrored and with its faces listed the other way round: it is made or
 * refused alike, and what it makes has as many faces and as much volume. What differs is counted per operation, and none may.
 */
class SameEverywhereJvmTest {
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
