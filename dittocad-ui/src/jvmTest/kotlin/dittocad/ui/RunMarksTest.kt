package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.FaceName
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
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
}
