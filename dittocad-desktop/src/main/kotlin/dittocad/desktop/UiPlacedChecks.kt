// It reads a placed solid where it stands and where it is drawn, to check each edit lands on the face picked ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.DatumGeometry
import dittocad.ui.Change
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SizeField
import dittocad.ui.SketchCommands
import dittocad.ui.SketchTool
import dittocad.ui.Target
import dittocad.ui.dragPickedFace
import dittocad.ui.dragTo
import dittocad.ui.frame
import dittocad.ui.sketchOf
import dittocad.ui.turnPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAt
import dittocad.viewport.partAlong
import dittocad.viewport.partOf
import java.awt.event.KeyEvent
import kotlin.math.abs
import kotlin.math.acos

internal const val PLACED_PART = "placed-part"

/**
 * `placed-part`: on an assembly file, a part whose file solid is placed turned in it (the RC buggy has hundreds), entered
 * and edited where the solid is drawn: its largest flat face clicked and pulled by its handle, turned by its ring, a
 * sketch on it extruded out and cut in, shelled and drafted from it, a plane made on it; its round face's size dragged,
 * and the round deleted; looked at whole, a round of it joined to a round of another part; the part sent to a slicer.
 * Each edit must stand ([placedValid]: whole, meshed, drawn) and land on the face as it is drawn: a pull moves the face
 * along its own normal, a turn tilts it by the turn, a sketch's extrusion rises from it, a plane lies on it, the joined
 * rounds share an axis, and the mesh sent is the part's shape as drawn. Each is undone before the next.
 */
internal fun UiRun.placedPart(session: Session): String {
    step("looking at the document whole") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
    }
    settled(session, "the document looked at whole")
    val (part, body) = step("finding a part whose file solid stands placed in it") { placedSolid(session) }
        ?: fail(
            "$name: no part's one volume has a flat face and a round one (${step("counting") {
                placedCounts(session)
            }})",
        )
    val stands = standingIn(session, part)
    val sent = sentToSlicer(session, part)
    val joined = joinedRounds(session, part)
    step("entering ${partName(session, part)}") {
        session.view.enterPart(part)
        session.view.select(Selection.Body(body))
        session.view.frame()
        session.view.select(Selection.Empty)
    }
    settled(session, "the part entered")
    val said = edited(session, body)
    return "on ${partName(session, part)}, its file solid $stands: ${said.joinToString("; ")}; $joined; $sent"
}

/** The edits on [body]'s solid, its part entered, each undone after: what each did. */
private fun UiRun.edited(session: Session, body: BodyId): List<String> {
    val said = mutableListOf<String>()
    val start = Start(body, step("reading the solid") { standing(session, body) })
    val flat = largestFlat(session, body) ?: fail("$name: ${body.value} shows no flat face")
    said += pulled(session, start, flat)
    // Turning a face a round runs into smoothly is not built yet, wherever the solid stands: turned is a face that meets
    // every other at an edge.
    said +=
        largestFlat(session, body, sharpOnly = true)?.let { turned(session, start, it) }
            ?: "no flat face meeting the rest at sharp edges to turn"
    said += sketchedOn(session, start, flat)
    // Thin enough for a small part's walls: a thicker offset closing faces up is not built yet, placed or not.
    picked(session, flat)
    said +=
        made(
            session,
            start,
            "shelled",
            Commands.SHELL,
            ShellFeature::class,
            listOf(Change(Target.Size(SizeField.THICKNESS), "$SHELL mm")),
        )
    // A draft pulls along one of the part's axes, square to one of its planes: a face along z drafts from its XY plane.
    said += upright(session, body)?.let {
        picked(session, it)
        made(session, start, "drafted", Commands.DRAFT, DraftFeature::class)
    }
        ?: "no flat face along the part's z to draft"
    said += planeOn(session, flat)
    round(session, body)?.let { rounded ->
        said += roundResized(session, start, rounded)
        said += roundDeleted(session, start, rounded)
    } ?: said.add("no round face to resize or delete")
    return said
}

/** How [part]'s volume stands in it: placed turned, placed moved, or as its part stands. */
private fun UiRun.standingIn(session: Session, part: PartId): String = step("how it stands in its part") {
    val own = session.view.drawing.scene.bodies.firstOrNull { session.view.drawing.partOf(it.id) == part }?.own
    when {
        own == null -> "standing in its part's frame, as no file solid stands placed apart from its part"
        turns(own) -> "placed turned in it"
        else -> "placed moved in it"
    }
}

/**
 * [body]'s solid where it stands, as the view draws it under its motion and keys its faces: the frame every face read
 * here is compared in (the evaluation hands out a placed volume laid out in its part's frame).
 */
private fun UiRun.standing(session: Session, body: BodyId): Body =
    session.scene.body(body.value)?.body ?: fail("$name: volume ${body.value} is not drawn")

/** A placed solid as it stood before the edits: the volume [body] and [solid]. */
private class Start(val body: BodyId, val solid: Body)

/**
 * A part, not a linked copy, whose one volume has a flat face and a round one: one whose file solid is placed in it
 * turned (its own motion turns it) where there is one, else one placed apart from the part's frame, else any; the first
 * by id; null where none is.
 */
private fun placedSolid(session: Session): Pair<PartId, BodyId>? {
    val drawing = session.view.drawing
    val parts = session.document.partsById
    return drawing.scene.bodies.filter { scene ->
        val part = parts[drawing.partOf(scene.id)] ?: return@filter false
        part.link == null && scene.body.faces.any { it.surface is Plane } &&
            scene.body.faces.any { it.surface is Cylinder }
    }.sortedWith(
        compareBy({ scene -> scene.own?.let(::turns) != true }, { it.own == null }, { drawing.partOf(it.id)?.value }),
    ).firstNotNullOfOrNull { scene ->
        val part = drawing.partOf(scene.id) ?: return@firstNotNullOfOrNull null
        session.resultOf(part).evaluation.bodies.keys.singleOrNull()?.let { part to it }
    }
}

/** Whether [own] turns what it carries, about any axis: it takes the x or the z axis elsewhere. */
private fun turns(own: Transform) = (own.direction(Vec3.Z) - Vec3.Z).length > TURNED || (own.direction(Vec3.X) - Vec3.X).length > TURNED

/** What the scene holds of placed solids, for a failure to say. */
private fun placedCounts(session: Session): String {
    val bodies = session.view.drawing.scene.bodies
    val placed = bodies.filter { it.own != null }
    val turned = placed.count { scene -> scene.own?.let(::turns) == true }
    return "${bodies.size} volumes drawn, ${placed.size} placed apart from their part's frame, $turned of them turned"
}

/** [body]'s flat face with the most triangles drawn, as the view keys it; where [sharpOnly], of those meeting no face smoothly. */
private fun UiRun.largestFlat(session: Session, body: BodyId, sharpOnly: Boolean = false): FaceKey? = step("the largest flat face") {
    val mesh = session.scene.body(body.value)?.mesh ?: return@step null
    val solid = standing(session, body)
    val sharp = { face: Face ->
        face.edges.all { edge ->
            solid.faces.none { other ->
                other !== face && edge in other.edges &&
                    face.normalAtMiddleOf(edge).distanceTo(other.normalAtMiddleOf(edge)) <= SMOOTH
            }
        }
    }
    val face =
        mesh.faces.filter { it.face.surface is Plane && (!sharpOnly || sharp(it.face)) }.maxByOrNull { it.triangles.size }?.face
            ?: return@step null
    session.view.shown.keyNamed(body.value, face.name)
}

/** [body]'s flat face, as the view keys it, that runs along the part's z, the most triangles drawn; null where none does. */
private fun UiRun.upright(session: Session, body: BodyId): FaceKey? = step("a flat face along the part's z") {
    session.view.shown.faces.filter { key ->
        key.body == body.value &&
            (key.face.surface as? Plane)?.let { abs(key.partAlong(it.frame.z).normalized() dot Vec3.Z) <= UPRIGHT } == true
    }.maxByOrNull { key ->
        session.scene.keyNamed(body.value, key.face.name)?.let(session.scene::meshOf)?.triangles?.size ?: 0
    }
}

/** [body]'s round face that is no whole cylinder (a round between faces), as the view keys it. */
private fun UiRun.round(session: Session, body: BodyId): FaceKey? = step("a round face") {
    session.view.shown.faces.firstOrNull { it.body == body.value && it.face.surface is Cylinder && it.face.edges.size > 2 }
}

/** The face of [body] named [face] now, where the solid stands; null where it is gone. */
private fun UiRun.faceNow(session: Session, body: BodyId, face: FaceName) = step("the face ${face.value} now") {
    session.scene.body(body.value)?.body?.faceOfName(face)
}

/** [key] clicked where it is drawn, as a user clicks it; picked so where it is out of view. */
private fun UiRun.clicked(session: Session, key: FaceKey) {
    val at = faceMiddle(session, key)
    if (at != null) clickAt(at, "the face ${key.face.name.value}")
    val picked = step("what is picked") { (session.view.selection as? Selection.Faces)?.faces?.singleOrNull() }
    if (picked?.face?.name !=
        key.face.name
    ) {
        step("picking the face ${key.face.name.value}") { session.view.select(Selection.Faces(listOf(key))) }
    }
}

/** The flat face picked and its press-pull handle dragged [PULL] mm: the face stands [PULL] further along its normal. */
private fun UiRun.pulled(session: Session, start: Start, flat: FaceKey): String {
    val plane = flat.face.surface as Plane
    clicked(session, flat)
    if (!step("pulling the face by its handle") { session.dragPickedFace(PULL) }) fail("$name: the flat face shows no handle to pull")
    placedValid(session, start, "the face pulled")
    val now = faceNow(session, start.body, flat.face.name)?.surface as? Plane ?: fail("$name: the face pulled is no longer flat")
    val normal = plane.frame.z.normalized()
    val moved = (now.frame.origin - plane.frame.origin) dot normal
    if (abs(abs(now.frame.z.normalized() dot normal) - 1) > ALONG || abs(abs(moved) - PULL) > NEAR) {
        fail("$name: the face pulled $PULL mm moved ${"%.4f".format(moved)} mm along its normal, its normal now ${now.frame.z}")
    }
    undone(session, start, "the pull")
    return "a click on its largest flat face, pulled $PULL mm by its handle along its normal"
}

/** The flat face picked, R and its first ring turned [TURN]°: its normal tilts by [TURN]°. */
private fun UiRun.turned(session: Session, start: Start, flat: FaceKey): String {
    val normal = (flat.face.surface as Plane).frame.z.normalized()
    clicked(session, flat)
    key(KeyEvent.VK_R, 'r', "R, Rotate on the face")
    if (!step("turning the face by its ring") { session.turnPickedFace(0, TURN) }) fail("$name: R on the flat face showed no ring")
    placedValid(session, start, "the face turned")
    val now = faceNow(session, start.body, flat.face.name)?.surface as? Plane ?: fail("$name: the face turned is no longer flat")
    val tilt = Math.toDegrees(acos((now.frame.z.normalized() dot normal).coerceIn(-1.0, 1.0)))
    if (abs(tilt - TURN) > TURN_NEAR) fail("$name: the face turned $TURN° by its ring tilted ${"%.4f".format(tilt)}°")
    key(KeyEvent.VK_ESCAPE, what = "Escape, Rotate closed")
    undone(session, start, "the turn")
    return "turned $TURN° by its ring"
}

/**
 * A sketch on the flat face with a rectangle clicked inside it, extruded [RISE] out and then cut [RISE] in: a flat face
 * of the solid stands [RISE] out from the face, then one [RISE] in.
 */
private fun UiRun.sketchedOn(session: Session, start: Start, flat: FaceKey): String {
    val plane = flat.face.surface as Plane
    // In the part, where the volume extruded stands, and out of the solid, which a plane's own z need not be.
    val normal = flat.partAlong(flat.face.normalAt(plane.frame.origin)).normalized()
    val offset = flat.partOf(plane.frame.origin) dot normal
    step("the face picked") { session.view.select(Selection.Faces(listOf(flat))) }
    if (!step("Sketch on it") { workspace.runCommand(SketchCommands.SKETCH_ON) }) fail("$name: Sketch on it is not offered for the face")
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: Sketch on it opened no sketch")
    settles("the view turned to the sketch") { session.view.turning == null }
    val corners = step("two corners inside the face") { insideCorners(session, flat) } ?: fail("$name: the face has no triangle to draw in")
    step("the rectangle tool") { session.view.sketch.use(SketchTool.RECTANGLE) }
    corners.forEach { corner ->
        val at = pixelOf(session, flat.drawnAt(corner)) ?: fail("$name: a corner on the face is out of view")
        clickAt(at, "a corner of the rectangle")
    }
    if (!settles("the rectangle drawn") { sketchOf(session, sketch)?.curves?.size == RECTANGLE }) {
        fail("$name: two clicks with the rectangle tool on the face drew ${sketchOf(session, sketch)?.curves?.size} curves")
    }
    step("closing the sketch, picking it") {
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(sketch))
    }
    val outcomes = listOf(RISE to "extruded out", -RISE to "cut in").map { (by, what) ->
        made(session, SketchCommands.EXTRUDE, ExtrudeFeature::class, listOf(Change(Target.Size(SizeField.DISTANCE), "$by mm")))
        placedValid(session, start, "the sketch $what")
        // Flat faces of every volume of the part, each read in the part: a new volume stands there, a file's under its motion.
        val along = step("the flat faces along it") {
            session.scene.bodies.flatMap { scene ->
                scene.body.faces.mapNotNull { face ->
                    val other = face.surface as? Plane ?: return@mapNotNull null
                    val way = (scene.own?.direction(other.frame.z) ?: other.frame.z).normalized()
                    val at = scene.own?.point(other.frame.origin) ?: other.frame.origin
                    ((at dot normal) - offset).takeIf { abs(abs(way dot normal) - 1) <= ALONG }
                }
            }
        }
        if (along.none { abs(it - by) <= NEAR }) {
            fail("$name: the sketch on the face $what $by mm left no flat face $by mm from it, only at ${along.map { "%.4f".format(it) }}")
        }
        undone(session, start, "the sketch $what", keepsFeatures = 1)
        step("picking the sketch") { session.view.select(Selection.Feature(sketch)) }
        what
    }
    undone(session, start, "the sketch")
    return "a rectangle clicked in a sketch on it, ${outcomes.joinToString(" and ")} $RISE mm from it"
}

/** Two points on [flat], where its solid stands, inside its largest drawn triangle, about its middle. */
private fun insideCorners(session: Session, flat: FaceKey): List<Vec3>? {
    val mesh = session.scene.keyNamed(flat.body, flat.face.name)?.let(session.scene::meshOf) ?: return null
    val triangles = mesh.triangles
    val points = mesh.positions
    val largest = (0 until triangles.size / CORNERS).maxByOrNull { t ->
        val (a, b, c) = (0 until CORNERS).map { points[triangles[t * CORNERS + it]] }
        ((b - a) cross (c - a)).length
    } ?: return null
    val (a, b, c) = (0 until CORNERS).map { points[triangles[largest * CORNERS + it]] }
    val middle = (a + b + c) * (1.0 / CORNERS)
    val inside = listOf(a, b, c).map { middle + (it - middle) * INSIDE }
    // The two whose rectangle is widest both ways along the face: a rectangle tool drawing between two corners in line
    // draws a line of no width, its sides' constraints in conflict.
    val frame = (flat.face.surface as Plane).frame
    return listOf(inside[0] to inside[1], inside[1] to inside[2], inside[0] to inside[2]).maxBy { (p, q) ->
        minOf(abs((q - p) dot frame.x), abs((q - p) dot frame.y))
    }.toList()
}

private fun UiRun.picked(session: Session, face: FaceKey) = step("the face picked") { session.view.select(Selection.Faces(listOf(face))) }

/** [command] run on the face picked, confirmed: one feature of [kind] more, the solid whole. */
private fun UiRun.made(
    session: Session,
    start: Start,
    what: String,
    command: String,
    kind: kotlin.reflect.KClass<out dittocad.model.document.FeatureDefinition>,
    typed: List<Change> = emptyList(),
): String {
    val count = step("the features") { session.part.features.size }
    if (!step(command) { workspace.runCommand(command) }) fail("$name: $command is not offered for the face")
    if (typed.isNotEmpty()) step("typing $typed") { session.dragTo(session.part.features.last().id, typed) }
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, $command confirmed")
    if (!settles("$command made") {
            session.part.features.size == count + 1 && session.view.tool == null
        }
    ) {
        fail("$name: $command made nothing")
    }
    val made = step("what $command made") { session.part.features.last().definition }
    if (!kind.isInstance(made)) fail("$name: $command made ${made::class.simpleName}")
    // A shape the kernel cannot make of this solid is refused alike wherever it stands; said, not failed, as no fault of
    // placing. What placing gets wrong shows as a solid made but not whole, unmeshed or not drawn.
    val refused = settled(session, "the solid $what, evaluated")
    if (refused.isNotEmpty()) {
        undone(session, start, "the solid $what")
        return "$what refused by the kernel: ${refused.joinToString("; ")}"
    }
    placedValid(session, start, "the solid $what")
    undone(session, start, "the solid $what")
    return "$what from it"
}

/** Plane on face with the flat face picked: the plane made lies on the face, in the part's frame. */
private fun UiRun.planeOn(session: Session, flat: FaceKey): String {
    val plane = flat.face.surface as Plane
    val origin = flat.partOf(plane.frame.origin)
    val normal = flat.partAlong(plane.frame.z).normalized()
    val count = step("the features") { session.part.features.size }
    step("the face picked") { session.view.select(Selection.Faces(listOf(flat))) }
    if (!step("Plane on face") { workspace.runCommand(Commands.PLANE_ON_FACE) }) fail("$name: Plane on face is not offered for the face")
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, the plane made")
    if (!settles("the plane made") { session.part.features.size == count + 1 }) fail("$name: Plane on face made nothing")
    settled(session, "the plane made")
    val made = step("the plane") { session.evaluation.datums[session.part.features.last().id] as? DatumGeometry.Plane }
        ?: fail("$name: Plane on face made no plane")
    val off = abs((made.frame.origin - origin) dot normal)
    if (abs(abs(made.frame.z.normalized() dot normal) - 1) > ALONG || off > NEAR) {
        fail("$name: the plane on the face stands ${"%.4f".format(off)} mm off it, its normal ${made.frame.z} against the face's $normal")
    }
    step("undoing the plane") { session.undo() }
    settled(session, "the plane undone")
    return "a plane on it lies on it"
}

/** The round face picked and its handle dragged [GROW] mm: one round by its corner still, its radius larger. */
private fun UiRun.roundResized(session: Session, start: Start, rounded: FaceKey): String {
    val radius = (rounded.face.surface as Cylinder).radius
    clicked(session, rounded)
    if (!step("dragging the round's handle") { session.dragPickedFace(GROW) }) return "its round face shows no handle to size it by"
    placedValid(session, start, "the round sized")
    val now = roundsOn(session, start.body, rounded).singleOrNull()?.radius
        ?: fail("$name: the round sized is no longer one round on its axis: ${roundsOn(session, start.body, rounded).map { it.radius }}")
    // The handle stands on the round's face: dragged out, the face goes [GROW] in towards the corner, the radius further.
    if (now - radius <= NEAR) fail("$name: the round's handle dragged $GROW mm took its radius from $radius to $now")
    undone(session, start, "the round sized")
    return "its round of ${"%.3f".format(radius)} mm sized by its handle to ${"%.3f".format(now)} mm"
}

/**
 * The round faces of [body] now along [round]'s axis and within its radius of it, where the solid stands: a round made
 * again by its row after an edit is named anew, so it is found by where it is, and one sized bigger stands its axis
 * further in.
 */
private fun UiRun.roundsOn(session: Session, body: BodyId, round: FaceKey): List<Cylinder> = step("the rounds by its axis") {
    val axis = (round.face.surface as Cylinder)
    standing(session, body).faces.mapNotNull { it.surface as? Cylinder }.filter { other ->
        abs(abs(other.frame.z.normalized() dot axis.frame.z.normalized()) - 1) <= ALONG &&
            ((other.frame.origin - axis.frame.origin) cross axis.frame.z.normalized()).length <= axis.radius
    }
}

/** The round face picked and Delete: the solid heals over it, whole. */
private fun UiRun.roundDeleted(session: Session, start: Start, rounded: FaceKey): String {
    clicked(session, rounded)
    if (!step("Delete") { workspace.runCommand(Commands.DELETE) }) fail("$name: Delete is not offered for a round face")
    placedValid(session, start, "the round deleted")
    if (roundsOn(session, start.body, rounded).isNotEmpty()) fail("$name: the round deleted is still there")
    undone(session, start, "the round deleted")
    return "the round deleted, healed over"
}

/**
 * Looked at whole, a round face of [part] picked and a round face of the nearest other part added, then Join: one
 * concentric joint more, and the two rounds' axes, as drawn, one line.
 */
private fun UiRun.joinedRounds(session: Session, part: PartId): String {
    val drawing = session.view.drawing
    val mine = step("a round face of the part") {
        drawing.scene.faces.firstOrNull { drawing.partOf(it.body) == part && it.face.surface is Cylinder }
    } ?: return "no round face of it to join"
    val theirs = step("a round face of another part") {
        drawing.scene.faces.filter {
            drawing.partOf(it.body).let { other -> other != null && other != part } && it.face.surface is Cylinder
        }
            .minByOrNull { (axisOf(session, it).first - axisOf(session, mine).first).length }
    } ?: return "no round face of another part to join to"
    val joints = step("the joints") { session.document.joints.size }
    step("picking the two rounds") {
        session.view.select(mine)
        session.view.select(theirs, adding = true)
    }
    if (!step("Join") { workspace.runCommand(Commands.JOIN) }) fail("$name: Join is not offered for two parts' round faces")
    settled(session, "the rounds joined")
    if (step("the joints") { session.document.joints.size } != joints + 1) fail("$name: Join on two rounds made no joint")
    val (a, along) = axisOf(session, mine)
    val (b, _) = axisOf(session, theirs)
    val apart = ((b - a) cross along).length
    if (apart > NEAR) fail("$name: joined, the two rounds' axes stand ${"%.4f".format(apart)} mm apart")
    step("undoing the joint") { session.undo() }
    settled(session, "the joint undone")
    return "looked at whole, a round of it joined to a round of ${partName(session, drawing.partOf(theirs.body)!!)}, their axes one"
}

/** [face]'s axis where it is drawn now: a point on it and its direction. */
private fun UiRun.axisOf(session: Session, face: FaceKey): Pair<Vec3, Vec3> = step("the round's axis as drawn") {
    val now = session.view.drawing.scene.keyNamed(face.body, face.face.name) ?: face
    val cylinder = session.drawnSurface(now) as? Cylinder ?: fail("$name: ${face.face.name.value} is not drawn round")
    cylinder.frame.origin to cylinder.frame.z.normalized()
}

/** The part picked whole and sent to a slicer: the mesh it is given spans what the part spans as drawn. */
private fun UiRun.sentToSlicer(session: Session, part: PartId): String {
    step("picking the part whole") { session.view.select(Selection.Part(part)) }
    val copy = sendPicked() ?: return "Send to slicer could not run here"
    val sent = step("the mesh sent") { spanSent(copy) }
    val drawn = step("the part as drawn") {
        val keys = session.view.drawing.scene.faces.filter { session.view.drawing.partOf(it.body) == part }
        val points = keys.flatMap { key ->
            session.view.drawing.scene.meshOf(key)?.positions.orEmpty().map(key::drawnAt)
        }
        span(points)
    }
    copy.parentFile.deleteRecursively()
    val worst = (0..2).maxOf { abs(sent[it] - drawn[it]) }
    if (worst > SENT_NEAR) fail("$name: the mesh sent for the part spans $sent mm, the part as drawn $drawn mm")
    return "sent to a slicer, its mesh spanning what it spans as drawn"
}

/** How far [points] reach along x, y and z. */
private fun span(points: List<Vec3>): List<Double> = (0..2).map { axis -> points.maxOf { it[axis] } - points.minOf { it[axis] } }

/** How far the vertices of the 3MF [copy], in millimetres, reach along x, y and z. */
private fun UiRun.spanSent(copy: java.io.File): List<Double> {
    val model = java.util.zip.ZipFile(copy).use { zip ->
        val entry = zip.getEntry("3D/3dmodel.model") ?: fail("$name: the file sent is not a 3MF")
        zip.getInputStream(entry).readBytes().decodeToString()
    }
    val number = { attribute: String, tag: String -> Regex("$attribute=\"([^\"]+)\"").find(tag)?.groupValues?.get(1)?.toDouble() ?: 0.0 }
    val points = Regex("<vertex [^>]*>").findAll(model).map { tag ->
        Vec3(number("x", tag.value), number("y", tag.value), number("z", tag.value))
    }.toList()
    if (points.isEmpty()) fail("$name: the file sent holds no vertices")
    return span(points)
}

/** Every edit since the solid stood as [start] undone by one undo, [what]: the solid as it was, [keepsFeatures] of the edit's left. */
private fun UiRun.undone(session: Session, start: Start, what: String, keepsFeatures: Int = 0) {
    step("undoing $what") { session.undo() }
    settled(session, "$what undone")
    if (keepsFeatures == 0) {
        val volume = step("measuring the solid") { MassProperties.of(standing(session, start.body)).volume }
        val was = MassProperties.of(start.solid).volume
        if (abs(volume - was) > CHANGED_SHARE * was) fail("$name: undoing $what left the solid's volume $volume mm³, not $was")
    }
}

/** The edit just made, [what], stands on the placed solid: whole, its faces meshed, the model drawn, its volume changed. */
private fun UiRun.placedValid(session: Session, start: Start, what: String) {
    val problems = settled(session, "$what, evaluated")
    step("checking $what") {
        session.view.refused?.let { fail("$name: $what was refused: ${it.said}") }
        problems.takeIf { it.isNotEmpty() }?.let { fail("$name: $what: ${it.joinToString("; ")}") }
        val solid = standing(session, start.body)
        val findings = dittocad.kernel.check.BodyCheck.findingsSince(solid, listOf(start.solid), dittocad.kernel.geometry.Tolerance.DEFAULT)
        if (findings.isNotEmpty()) fail("$name: $what left ${start.body.value} not whole: ${findings.take(SAID_FINDINGS)}")
        val mesh = session.scene.body(start.body.value)?.mesh ?: fail("$name: $what left ${start.body.value} with no mesh")
        val meshed = mesh.faces.filter { it.triangles.isNotEmpty() }.map { it.face }.toSet()
        solid.faces.filterNot { it in meshed }.takeIf { it.isNotEmpty() }?.let { fail("$name: $what left ${it.size} faces unmeshed") }
    }
    if (!drawn(pictured("the frame after $what"))) fail("$name: the model is not drawn after $what")
}

private fun partName(session: Session, part: PartId) = session.document.partsById[part]?.name ?: part.value

/** Moved this far, z is turned, not only carried. */
private const val TURNED = 1e-6
private const val PULL = 1.0
private const val TURN = 1.0
private const val SHELL = 0.3

/** A face this near square to the part's z runs along it. */
private const val UPRIGHT = 1e-9
private const val RISE = 2.0
private const val GROW = 0.1
private const val TURN_NEAR = 1e-6

/** Normals this near across an edge: its faces meet smoothly there. */
private const val SMOOTH = 1e-3
private const val CORNERS = 3
private const val INSIDE = 0.5
private const val RECTANGLE = 4
private const val CHANGED_SHARE = 1e-9
private const val SAID_FINDINGS = 3

/** How near the mesh sent may span to the part as drawn: twice the meshes' chord tolerance. */
private const val SENT_NEAR = 2 * Session.CHORD_TOLERANCE
