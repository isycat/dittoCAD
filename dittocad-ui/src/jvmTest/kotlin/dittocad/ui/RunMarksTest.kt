package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.FaceName
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.MarkRuns
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Marks held in runs give each face the mark it was given, and hold a run of faces marked alike as one mark. */
class RunMarksTest {
    private val marks = listOf(null, Mark(Rgb(1, 2, 3), 0.5), Mark(Rgb(4, 5, 6), 0.25))

    @Test
    fun eachFaceHasTheMarkItWasGiven() {
        val random = Random(7)
        repeat(50) {
            val bodies = List(random.nextInt(0, 30)) { random.nextInt(0, 12) }
            val given = mutableListOf<Mark?>(null)
            val making = RunMarks.Making(bodies.sum() + 1)
            for (faces in bodies) {
                making.body(given.size, faces)
                // Some bodies marked alike throughout, others face by face.
                val alike = random.nextBoolean()
                val first = marks.random(random)
                // Some marked whole at once, as a body none of whose faces is lit is.
                if (alike && random.nextBoolean()) {
                    repeat(faces) { given += first }
                    making.alike(first)
                    continue
                }
                repeat(faces) {
                    val mark = if (alike) first else marks.random(random)
                    given += mark
                    making.face(mark)
                }
            }
            val made = making.made()
            assertEquals(given.size, made.size)
            given.indices.forEach { assertSame(given[it], made[it], "face $it of $bodies") }
            assertEquals(null, made.getOrNull(given.size))
        }
    }

    @Test
    fun manyBodiesMarkedAlikeAreOneRun() {
        val making = RunMarks.Making(1 + 600 * 100)
        repeat(600) { body ->
            making.body(1 + body * 100, 100)
            repeat(100) { making.face(marks[1]) }
        }
        val made = making.made()
        assertTrue((1..60_000).all { made[it] === marks[1] })
        assertEquals(null, made[0])
    }

    /**
     * Bodies marked whole, none of their faces lit, are marked as when each face is asked: picked and pointed faces
     * lit, faces out of reach faded, those asked one by one as their reach says, a see-through body's faces so.
     */
    @Test
    fun bodiesMarkedWholeAreMarkedAsFaceByFace() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.box(Vec3(10.0, 10.0, 10.0), "box $index").orThrow()
            SceneBody("box $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(200, 200, 200))
        }
        val scene = Scene(bodies)
        val faceOf = { body: Int, face: Int -> FaceKey(bodies[body].id, bodies[body].body.faces[face]) }
        val reach = PicksReach({ id -> if (id == "box 5") null else id != "box 4" }) { it.face == bodies[5].body.faces[2] }
        val seeThrough = { id: String -> id == "box 2" }
        val lit = Highlights(listOf(faceOf(1, 3)), listOf(faceOf(3, 0), faceOf(1, 3)), emptySet(), whole = false)
        // A failure naming no face drawn has every face asked alone.
        val asked = Highlights(lit.picked, lit.pointed, setOf(FaceName("no face drawn")), whole = false)
        val whole = marksOf(scene, lit, reach, DittoColorScheme, seeThrough)
        val faceByFace = marksOf(scene, asked, reach, DittoColorScheme, seeThrough)
        assertEquals(faceByFace.toList(), whole.toList())
        assertTrue(whole.count { it != null } > 0 && whole.distinct().size > 3, "marks given: ${whole.distinct()}")

        // A failure naming a face: marked so where the face is in reach, faded with the rest of its body where it is not.
        val named = bodies[0].body.faces[1].name
        val failing = marksOf(scene, Highlights(emptyList(), emptyList(), setOf(named), whole = false), reach, DittoColorScheme, { false })
        val firstOf = { body: Int -> 1 + bodies.take(body).sumOf { it.mesh.faces.size } }
        val idOf = { body: Int, name: FaceName -> firstOf(body) + bodies[body].mesh.faces.indexOfFirst { it.face.name == name } }
        val reachedFace = idOf(0, named)
        assertTrue(
            failing[reachedFace] != null && failing[reachedFace] != failing[reachedFace + 1],
            "the face named, in reach, marked as failing",
        )
        val outOfReach = (firstOf(4) until firstOf(5)).map { failing[it] }.distinct()
        assertEquals(1, outOfReach.size, "a body out of reach faded whole, a face of the same name or not: $outOfReach")
    }

    /**
     * The marks of the bodies drawn after a scene's own, kept from the scene before, are those made anew: while they are
     * the same, marked alike and none of their faces lit, they are not made again; once one is reached otherwise, seen
     * through, or a face of it lit, they are marked as it now says.
     */
    @Test
    fun theMarksOfTheBodiesAfterAScenesOwnAreKeptOnlyWhileTheyAreMarkedAlike() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.box(Vec3(10.0, 10.0, 10.0), "box $index").orThrow()
            SceneBody("box $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(200, 200, 200))
        }
        val after = SceneBodies(bodies.drop(2))
        val kept = MarksKept()
        val faceOf = { body: Int, face: Int -> FaceKey(bodies[body].id, bodies[body].body.faces[face]) }
        var reached = setOf("box 0", "box 1")
        var through = emptySet<String>()
        val reach = PicksReach({ it in reached }) { it.body in reached }
        val seeThrough = { id: String -> id in through }
        fun same(lit: Highlights, step: String) {
            val scene = Scene(bodies.take(2), after)
            assertEquals(
                marksOf(scene, lit, reach, DittoColorScheme, seeThrough).toList(),
                marksOf(scene, lit, reach, DittoColorScheme, seeThrough, kept).toList(),
                step,
            )
        }
        val ownLit = Highlights(listOf(faceOf(0, 1)), listOf(faceOf(1, 2)), emptySet(), whole = false)
        same(ownLit, "first made")
        repeat(3) { same(ownLit, "again, the bodies after kept") }
        assertEquals(1, kept.madeAgain, "the bodies after marked once while they are marked alike")
        reached = reached + "box 4"
        same(ownLit, "a body after reached")
        through = setOf("box 3")
        same(ownLit, "a body after seen through")
        same(Highlights(listOf(faceOf(5, 0)), emptyList(), emptySet(), whole = false), "a face after picked")
        same(Highlights(emptyList(), emptyList(), setOf(bodies[4].body.faces[1].name), whole = false), "a failure named")
        assertEquals(4, kept.madeAgain, "made again for each change but the face picked, which marks them all anew")
    }

    /**
     * The marks of a scene's own bodies laid over those kept from before an edit are those made anew, whichever body the
     * edit drew anew and whichever is lit, and say that only the bodies drawn anew or lit may be marked otherwise.
     */
    @Test
    fun theMarksOfAScenesOwnBodiesAreLaidOverThoseBeforeAnEdit() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.box(Vec3(10.0, 10.0, 10.0), "box $index").orThrow()
            SceneBody("box $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(200, 200, 200))
        }
        val found = SceneBodies(bodies)
        val again = { at: Int -> bodies[at].let { SceneBody(it.id, it.body, it.mesh, Rgb(10, 10, 10)) } }
        val kept = MarksKept()
        val reach = PicksReach.ofBodies(listOf("all but box 4")) { it != "box 4" }
        val seen = SeenThrough(setOf("box 5"))
        val lit = { body: Int ->
            Highlights(listOf(FaceKey(bodies[body].id, bodies[body].body.faces[1])), emptyList(), emptySet(), whole = false)
        }
        val scenes =
            listOf(found, checkNotNull(found.patched(listOf(again(2)))), checkNotNull(found.patched(listOf(again(3)))).then(emptyList()))
        var last: List<Mark?> = emptyList()
        for (own in scenes) {
            for (body in listOf(0, 2, 4)) {
                val scene = Scene(own, SceneBodies.NONE)
                val marks = marksOf(scene, lit(body), reach, DittoColorScheme, seen, kept)
                assertEquals(marksOf(scene, lit(body), reach, DittoColorScheme, seen).toList(), marks.toList(), "box $body lit")
                val first = own.firstAt(1) + 1
                val alike = (marks as MarkRuns).markedAs(last, first, first + bodies[1].mesh.faces.size - 1)
                assertEquals(last.isNotEmpty(), alike, "box 1, neither drawn anew nor lit, marked as before")
                last = marks
            }
        }
        assertEquals(6L + 3 + 5 + 6, kept.ownMarked, "each body once, then those lit or drawn anew")
    }

    /**
     * Marks say a body's faces are marked as before only where every face of it has the very mark it had: so the view
     * passes by the faces of the bodies not lit, and the bodies drawn after the scene's own whole while they are kept.
     */
    @Test
    fun marksSayABodyIsMarkedAsBeforeOnlyWhereEachFaceIs() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.box(Vec3(10.0, 10.0, 10.0), "box $index").orThrow()
            SceneBody("box $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(200, 200, 200))
        }
        val scene = Scene(bodies.take(2), SceneBodies(bodies.drop(2)), aside = 1..1)
        val kept = MarksKept()
        val faceOf = { body: Int, face: Int -> FaceKey(bodies[body].id, bodies[body].body.faces[face]) }
        val reach = PicksReach.ofBodies { it == "box 0" || it == "box 1" }
        val looks = listOf(
            Highlights(listOf(faceOf(0, 1)), emptyList(), emptySet(), whole = false),
            Highlights(listOf(faceOf(0, 2)), listOf(faceOf(1, 0)), emptySet(), whole = false),
            Highlights(listOf(faceOf(0, 2)), emptyList(), emptySet(), whole = false),
            Highlights(listOf(faceOf(4, 0)), emptyList(), emptySet(), whole = false),
            Highlights(emptyList(), emptyList(), emptySet(), whole = false),
        )
        val made = looks.map { marksOf(scene, it, reach, DittoColorScheme, { false }, kept) }
        val drawn = scene.bodies
        val firsts = drawn.runningFold(1) { first, body -> first + body.mesh.faces.size }
        var passed = 0
        for (now in made.indices) {
            for (was in made.indices) passed += passedBy(made[now], made[was], firsts, "look $now after $was")
        }
        assertTrue(passed > drawn.size * made.size, "most bodies passed by: $passed")
        // The bodies after the scene's own, kept from one look to the next, are passed by whole.
        assertTrue((made[2] as MarkRuns).markedAs(made[1], firsts[2], scene.faceCount), "the bodies after, kept, passed by at once")
    }

    // How many bodies, their faces from [firsts], [now] says are marked as [was] marks them, each face of them checked so.
    private fun passedBy(now: List<Mark?>, was: List<Mark?>, firsts: List<Int>, step: String): Int = (0 until firsts.size - 1).count { at ->
        val (first, last) = firsts[at] to firsts[at + 1] - 1
        (now as MarkRuns).markedAs(was, first, last).also { passed ->
            if (passed) (first..last).forEach { assertSame(was[it], now[it], "face $it of body $at, $step") }
        }
    }
}
