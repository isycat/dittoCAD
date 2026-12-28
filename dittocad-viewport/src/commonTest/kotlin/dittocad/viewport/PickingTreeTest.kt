package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import kotlin.math.log2
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ray finds the face it meets first by looking only at the faces near it, and finds the same face measuring every face
 * would: the one met nearest, the earlier in the scene where two are met as near.
 */
class PickingTreeTest {
    private val grey = Rgb(202, 209, 238)

    // A grid of boxes, touching and apart, so rays meet shared sides at the same distance too.
    private val scene = Scene(
        (0 until 8).flatMap { i ->
            (0 until 8).map { j ->
                val frame = Frame(Vec3(i * 1.0 + (if (j % 2 == 0) 0.0 else 0.4), j * 1.5, (i + j) % 3 * 0.5), Frame.WORLD.x, Frame.WORLD.y)
                val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i$j", frame).orThrow()
                SceneBody("b$i$j", box, Tessellator().mesh(box).orThrow(), grey)
            }
        } + (0 until 3).map { k ->
            // Round volumes, whose faces are many triangles each: a ray finds its triangle among them by their own tree.
            val frame = Frame(Vec3(1.5 + k * 2.5, 5.0, 1.0), Frame.WORLD.x, Frame.WORLD.y)
            val round = Solids.cylinder(0.9, 1.2, "c$k", frame).orThrow()
            SceneBody("c$k", round, Tessellator(chordTolerance = 0.001).mesh(round).orThrow(), grey)
        },
    )

    @Test
    fun aRayFindsWhatMeasuringEveryFaceFinds() {
        val picking = Picking(scene)
        picking.warm { true }
        val random = Random(361)
        repeat(400) {
            val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
            val target = Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5))
            val ray = Ray(origin, (target - origin).normalized())
            val everyFace = scene.bodies.flatMap { body ->
                body.mesh.faces.mapNotNull { mesh ->
                    picking.nearestHit(ray, mesh).takeIf { it.isFinite() }?.let { FaceKey(body.id, mesh.face) to it }
                }
            }.sortedBy { it.second }
            assertEquals(everyFace, picking.hitsAlong(ray), "all faces from $origin to $target")
            assertEquals(everyFace.firstOrNull(), picking.hitAt(ray), "the ray from $origin to $target")
        }
    }

    @Test
    fun aHeldPressSearchesOnlyTheFacesNearItsRayWithinOneMesh() {
        val mesh = BodyMesh(scene.bodies.flatMap { it.mesh.faces }, emptyList())
        val body = SceneBody("grid", scene.bodies.first().body, mesh, grey)
        val picking = Picking(Scene(listOf(body)))
        picking.warm { true }
        val ray = Ray(Vec3(0.5, 0.5, 20.0), -Vec3.Z)
        val before = picking.work.count
        assertEquals(2, picking.hitsAlong(ray).size)
        assertTrue(picking.work.count - before < mesh.faces.size, "the search does not visit every face")
    }

    // The same bodies moved as a part placed elsewhere is: each mesh its source's moved, as the view draws other parts.
    private val placed = Transform.rotation(Vec3(0.3, 0.2, 1.0).normalized(), 0.7, Vec3(2.0, 3.0, 0.0)) after
        Transform.translation(Vec3(1.5, -2.0, 0.5))
    private val moved = Scene(
        scene.bodies.map { body ->
            val to = body.body.transformed(placed)
            SceneBody(body.id, to, body.mesh.movedTo(to, body.body, placed), grey)
        },
    )

    /**
     * A scene drawn again with one body changed, as each step of an edit draws the part edited anew and every other as it
     * was, puts only that body's box in a tree: the others' tree is the one the picking before made, and a ray finds
     * what measuring every face finds, the body changed and those gone included.
     */
    @Test
    fun aSceneWithOneBodyChangedTreesThatBodyAloneAndFindsWhatMeasuringEveryFaceFinds() {
        val first = Picking(scene)
        val down = Ray(Vec3(0.5, 0.5, 10.0), Vec3(0.0, 0.0, -1.0))
        first.hitAt(down)
        assertEquals(scene.bodies.size, first.bodiesTreed, "the first picking trees every body")
        var before = first
        repeat(STEPS) { step ->
            val changed = scene.bodies.first()
            val frame = Frame(Vec3(0.0, 0.0, 1.0 + step * 0.25), Frame.WORLD.x, Frame.WORLD.y)
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), changed.id, frame).orThrow()
            val edited = Scene(listOf(SceneBody(changed.id, box, Tessellator().mesh(box).orThrow(), grey)) + scene.bodies.drop(1))
            val picking = Picking(edited, before)
            assertEquals(picking.hitsAlong(down).firstOrNull(), picking.hitAt(down), "the ray down onto the body changed")
            assertEquals(1, picking.bodiesTreed, "step $step: bodies put in a tree again")
            val random = Random(step)
            repeat(100) {
                val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
                val ray = Ray(origin, (Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), 1.0) - origin).normalized())
                assertEquals(picking.hitsAlong(ray).firstOrNull(), picking.hitAt(ray), "step $step, the ray from $origin")
            }
            before = picking
        }
        // A body gone is found no more, though the tree it stood in is kept.
        val without = Picking(Scene(scene.bodies.drop(1)), before)
        assertEquals(without.hitsAlong(down).firstOrNull(), without.hitAt(down))
        assertTrue(without.hitAt(down)?.first?.body != scene.bodies.first().id, "the body gone is not found")
    }

    /**
     * A scene that draws the same bodies after its own as the scene before, as each step of one part's edit draws every
     * other part, walks and trees its own bodies alone: the bodies after are the picking before's. A ray finds what
     * measuring every face finds, the bodies after included, and once they change they are walked again.
     */
    @Test
    fun theBodiesDrawnAfterAScenesOwnAreThePickingBeforesWhileTheyAreTheSame() {
        val (own, rest) = scene.bodies.partition { it.id == "b00" || it.id == "c1" }
        val after = SceneBodies(rest)
        val down = Ray(Vec3(0.5, 0.5, 10.0), Vec3(0.0, 0.0, -1.0))
        val first = Picking(Scene(own, after)).also { it.hitAt(down) }
        assertEquals(scene.bodies.size, first.bodiesTreed, "the first picking trees every body")
        var before = first
        repeat(STEPS) { step ->
            val frame = Frame(Vec3(0.0, 0.0, 1.0 + step * 0.25), Frame.WORLD.x, Frame.WORLD.y)
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b00", frame).orThrow()
            val edited = Scene(listOf(SceneBody("b00", box, Tessellator().mesh(box).orThrow(), grey)) + own.drop(1), after)
            val picking = Picking(edited, before)
            assertEquals(picking.hitsAlong(down).firstOrNull(), picking.hitAt(down), "the ray down onto the body changed")
            assertEquals(own.size, picking.bodiesTreed, "step $step: the scene's own bodies alone put in a tree again")
            val random = Random(step + 40)
            repeat(100) {
                val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
                val ray = Ray(origin, (Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), 1.0) - origin).normalized())
                assertEquals(picking.hitsAlong(ray).firstOrNull(), picking.hitAt(ray), "step $step, the ray from $origin")
                assertEquals(Picking(edited).hitAt(ray), picking.hitAt(ray), "step $step, as a picking made anew finds")
            }
            before = picking
        }
        // The bodies after changed, one gone: walked again, and the one gone found no more.
        val fewer = Scene(own, SceneBodies(rest.drop(1)))
        val changed = Picking(fewer, before)
        val onGone = Ray(checkNotNull(rest.first().mesh.box).let { (it.min + it.max) * 0.5 } + Vec3(0.0, 0.0, 10.0), Vec3(0.0, 0.0, -1.0))
        assertEquals(changed.hitsAlong(onGone).firstOrNull(), changed.hitAt(onGone))
        assertTrue(changed.hitAt(onGone)?.first?.body != rest.first().id, "the body gone is not found")
        assertTrue(changed.bodiesTreed > 0, "the bodies after put in a tree again")
    }

    /**
     * A body's new mesh that keeps most faces' meshes from the one it replaces, as the mesher keeps every face an edit
     * left alone, bounds only the faces it changed: their boxes and their triangles' trees are the mesh before's. Each
     * step of a chamfer's drag on a large part bounded the part's every face again as its size looked where it is seen.
     */
    @Test
    fun aMeshKeepingFacesFromTheOneItReplacesBoundsOnlyTheFacesThatChanged() {
        val first = Picking(scene)
        first.warm { true }
        val round = scene.bodies.first { it.id == "c0" }
        // Its side, many triangles, made anew a little wider; its ends kept as the mesher keeps them, a new mesh each
        // sharing the points and triangles of the one before.
        val changed = round.mesh.faces.maxBy { it.triangles.size }
        val faces = round.mesh.faces.map { face ->
            if (face === changed) {
                FaceMesh(face.face, face.positions.map { Vec3(it.x * 1.01, it.y, it.z) }, face.normals, face.triangles.copyOf())
            } else {
                FaceMesh(face.face, face.positions, face.normals, face.triangles)
            }
        }
        val edited = Scene(scene.bodies.map { if (it === round) SceneBody(it.id, it.body, BodyMesh(faces, it.mesh.edges), grey) else it })
        val picking = Picking(edited, first)
        picking.warm { true }
        val triangles = changed.triangles.size / 3
        assertTrue(triangles > 32, "the side has a tree of its own triangles")
        assertEquals((changed.positions.size + triangles).toLong(), picking.work.count, "bounded again: the changed face alone")
        val random = Random(364)
        repeat(400) {
            val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
            val target = Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5))
            val ray = Ray(origin, (target - origin).normalized())
            assertEquals(picking.hitsAlong(ray).firstOrNull(), picking.hitAt(ray), "the ray from $origin to $target")
        }
    }

    /**
     * Each step of an edit puts in a tree the boxes of the faces it changed, every other face kept in the tree it was
     * in, the small trees of those changed joined as they grow: the faces changed since the first step were treed again
     * at every step, 210 over 20 steps of a face each, till a quarter of the body had changed and it was treed whole.
     */
    @Test
    fun anEditStepTreesTheFacesItChangedAlone() {
        val large = BodyMesh(scene.bodies.flatMap { it.mesh.faces }, emptyList())
        val box = Solids.box(Vec3(1.0, 1.0, 1.0), "large").orThrow()
        var mesh = large
        var picking = Picking(Scene(listOf(SceneBody("large", box, mesh, grey)))).also { it.warm { true } }
        var treed = 0L
        var most = 0L
        repeat(STEPS * 4) { step ->
            // A face made anew at each step, each another of the body's.
            val changed = step * 7 % mesh.faces.size
            mesh = BodyMesh(
                mesh.faces.mapIndexed { index, face ->
                    if (index == changed) {
                        FaceMesh(face.face, face.positions.map { it + Vec3(0.0, 0.0, 0.01) }, face.normals, face.triangles.copyOf())
                    } else {
                        face
                    }
                },
                emptyList(),
            )
            picking = Picking(Scene(listOf(SceneBody("large", box, mesh, grey))), picking).also { it.warm { true } }
            treed += picking.treed.count
            most = maxOf(most, picking.treed.count)
            val ray = Ray(Vec3(3.2, 4.1, 20.0), Vec3(0.0, 0.0, -1.0))
            assertEquals(picking.hitsAlong(ray).firstOrNull(), picking.hitAt(ray), "step $step: the ray down")
        }
        // A face a step, the layers joined as they grow, each face joined again as often as its layer doubles: a face's
        // tree about as many times as the steps' count has twos in it, never the body whole.
        val steps = STEPS * 4
        assertTrue(treed <= steps * (log2(steps.toDouble()).toLong() + 1), "$treed faces treed over $steps steps of a face each")
        assertTrue(most < large.faces.size / 4, "at most $most treed in a step, of ${large.faces.size}")
    }

    /**
     * Each step of an edit lists, of the faces of the meshes it replaces, only those it changed, to find its faces among:
     * a large body with one face changed a step, and beside it a body new at each step that shares no face, as a
     * preview does, listed every face of every mesh replaced again at each step (about 1 MB a step, 2026-11-25).
     */
    @Test
    fun anEditStepListsOnlyTheFacesItChangedToFindItsFacesAmong() {
        val large = BodyMesh(scene.bodies.flatMap { it.mesh.faces }, emptyList())
        val box = Solids.box(Vec3(1.0, 1.0, 1.0), "preview").orThrow()
        fun preview() = Tessellator().mesh(box).orThrow()
        fun sceneOf(mesh: BodyMesh, shown: BodyMesh) =
            Scene(listOf(SceneBody("large", box, mesh, grey), SceneBody("preview", box, shown, grey)))
        var mesh = large
        var picking = Picking(sceneOf(mesh, preview())).also { it.warm { true } }
        val listedFirst = picking.listed.count
        var listed = 0L
        repeat(STEPS) { step ->
            // One face made anew, the rest kept as the mesher keeps them.
            val changed = step % mesh.faces.size
            mesh = BodyMesh(
                mesh.faces.mapIndexed { index, face ->
                    if (index == changed) {
                        FaceMesh(face.face, face.positions.map { it + Vec3(0.0, 0.0, 0.01) }, face.normals, face.triangles.copyOf())
                    } else {
                        face
                    }
                },
                emptyList(),
            )
            picking = Picking(sceneOf(mesh, preview()), picking).also { it.warm { true } }
            listed += picking.listed.count
        }
        assertTrue(
            listed <= large.faces.size + STEPS * (STEPS + PREVIEW_FACES),
            "$listed faces listed over $STEPS steps (first $listedFirst), of ${large.faces.size}",
        )
    }

    @Test
    fun aMovedMeshIsSearchedAsItsSourceAndARayFindsWhatMeasuringEveryFaceFinds() {
        val picking = Picking(moved)
        assertEquals(0L, picking.work.count, "nothing bounded as the picking is made: warming bounds it, or a ray")
        val points = scene.bodies.sumOf { body -> body.mesh.faces.sumOf { it.positions.size } }.toLong()
        // Warmed as far as bounding each mesh's faces, and no further.
        var asked = 0
        picking.warm { asked++ < scene.bodies.size }
        assertEquals(points, picking.work.count, "warmed, the sources' points bounded, none of them moved to be")
        // Placed elsewhere again, as every other part is when a part is opened from the whole: nothing bounded anew.
        val again = Scene(
            scene.bodies.map { body ->
                val to = body.body.transformed(placed.inverse())
                SceneBody(body.id, to, body.mesh.movedTo(to, body.body, placed.inverse()), grey)
            },
        )
        assertEquals(0L, Picking(again, picking).work.count, "placed again, the sources' faces bounded as they were")
        val source = Picking(scene)
        val random = Random(363)
        repeat(400) {
            val origin = placed.point(Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0)))
            val target = placed.point(Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5)))
            val ray = Ray(origin, (target - origin).normalized())
            val hit = picking.hitAt(ray)
            assertEquals(picking.hitsAlong(ray).firstOrNull(), hit, "the ray from $origin to $target")
            val unmoved = placed.inverse().let { back -> source.hitAt(Ray(back.point(origin), back.direction(ray.direction))) }
            assertEquals(unmoved?.first?.body, hit?.first?.body, "the same body met as unmoved")
            assertEquals(unmoved?.second ?: 0.0, hit?.second ?: 0.0, 1e-9, "as far along the ray as unmoved")
        }
    }

    @Test
    fun whatHidesAPointIsWhatTheNearestHitSays() {
        val picking = Picking(scene)
        val random = Random(362)
        repeat(400) {
            val origin = Vec3(random.nextDouble(-5.0, 13.0), random.nextDouble(-5.0, 17.0), random.nextDouble(4.0, 12.0))
            val target = Vec3(random.nextDouble(0.0, 8.0), random.nextDouble(0.0, 12.0), random.nextDouble(0.0, 1.5))
            val ray = Ray(origin, (target - origin).normalized())
            val limit = (target - origin).length
            val nearest = picking.hitAt(ray)?.second ?: Double.POSITIVE_INFINITY
            assertEquals(nearest < limit, picking.meetsBefore(ray, limit), "the ray from $origin to $target")
        }
    }

    @Test
    fun aRayAfterWarmingMakesNoTreeOfTriangles() {
        // Down onto the round volumes, whose faces have trees of their own.
        val ray = Ray(Vec3(4.0, 5.0, 20.0), Vec3(0.0, 0.0, -1.0))
        val cold = Picking(scene)
        val coldBefore = cold.work.count
        val coldHit = cold.hitAt(ray)
        val coldWork = cold.work.count - coldBefore
        val warm = Picking(scene).also { it.warm { true } }
        val warmBefore = warm.work.count
        assertEquals(coldHit, warm.hitAt(ray), "the same face found")
        val warmWork = warm.work.count - warmBefore
        assertTrue(warmWork < coldWork, "warmed, the ray bounds no triangles: $warmWork against $coldWork")
    }

    @Test
    fun aRayLooksAtFarFewerPlacesThanThereAreFaces() {
        val picking = Picking(scene)
        val before = picking.work.count
        picking.hitAt(Ray(Vec3(3.2, 4.1, 20.0), Vec3(0.0, 0.0, -1.0)))
        val looked = picking.work.count - before
        assertTrue(looked < scene.faces.size / 2, "looked at $looked places for ${scene.faces.size} faces")
    }

    private companion object {
        const val STEPS = 5
        const val PREVIEW_FACES = 6
    }
}
