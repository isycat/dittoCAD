package dittocad.kernel.construct

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces
import kotlin.math.abs

internal fun Body.turnedRim(was: Body, groups: List<List<Round>>, radius: Double, tolerance: Tolerance): Body? {
    val rounds = groups.mapNotNull { it.singleOrNull() }
    if (groups.size < 2 || rounds.size != groups.size) return null
    val fit = tolerance.over(was)
    val arcs = rounds.mapNotNull { arcOf(it, was) }
    if (arcs.size != rounds.size || !arcs.oneRim(radius, fit)) return null
    val first = arcs.first()
    val names = rounds.mapTo(LinkedHashSet()) { it.face }
    val region = arcs.flatMapTo(LinkedHashSet()) { sidesOfRim(it) }
    return outcomeOf {
        val local = rimStock(region, fit) ?: return@outcomeOf null
        val section = Section.Round(radius, radius, BlendCorner.TOOL_ACCURATE)
        val cut = SectionCut.of(local, listOf(first.edge), section, names.first().value, fit) ?: return@outcomeOf null
        val tool = cut.circularCutter()
        if (local !== this && facesMeeting(tool.bounds, fit.linear).any { !local.holds(it) }) return@outcomeOf null
        val made = local.cutRim(tool, region, names, radius, fit) ?: return@outcomeOf null
        if (local === this) made else restoreRim(made, region, names.first())
    }.orNull()
}

// A disconnected solid can be cut alone only when its whole shell closes here and the tool misses every other shell.
private fun Body.rimStock(region: Set<Face>, fit: Tolerance): Body? {
    if (shelledHeld.value.count == 1) return this
    val box = region.map { it.box }.reduce { a, b -> a.union(b) }
    val near = facesMeeting(box, fit.linear)
    val held = near.toSet()
    val closed = near.all { face -> face.edges.all { edge -> facesOn(edge).all { it in held } } }
    val above = Aabb(box.minX, box.minY, box.minZ, box.maxX, box.maxY, maxOf(box.maxZ, extent.maxZ))
    if (!closed || anyFaceMeeting(above, fit.linear) { it !in held }) return null
    return Body(near).takeIf { it.shells.size == 1 && it.properties.volume > 0.0 }
}

private fun Body.restoreRim(made: Body, region: Set<Face>, name: FaceName): Body? {
    val pieces = region.associateWith { listOf(made.facesAnswering(it.name).singleOrNull() ?: return null) }
    val fillet = made.facesAnswering(name).singleOrNull() ?: return null
    return carriedBody(this, pieces, listOf(fillet))
}

private class RimArc(val edge: Edge, val wall: Face, val foot: Face, val surface: Torus) {
    fun sharesSection(other: RimArc, fit: Tolerance): Boolean =
        foot === other.foot && wall.forward == other.wall.forward && wall.surface == other.wall.surface &&
            surface.major == other.surface.major && surface.minor == other.surface.minor &&
            surface.frame.origin == other.surface.frame.origin && edge.curve.coincidesWith(other.edge.curve, fit)
}

private fun List<RimArc>.oneRim(radius: Double, fit: Tolerance): Boolean {
    val first = first()
    return radius > first.surface.minor && all { first.sharesSection(it, fit) } && distinctBy { it.wall }.size == size
}

private fun Body.arcOf(round: Round, was: Body): RimArc? {
    val surface = was.faceNamed(round.face)?.surface as? Torus ?: return null
    val (a, b) = round.pairs().singleOrNull() ?: return null
    val sides = listOfNotNull(faceNamed(a), faceNamed(b))
    return arcOn(sides, surface)?.takeIf { round.arc.convex && it.edge.curve is Circle }
}

private fun Body.arcOn(sides: List<Face>, surface: Torus): RimArc? {
    val wall = sides.singleOrNull { it.surface is Cylinder } ?: return null
    val foot = sides.singleOrNull { it.surface is Cone } ?: return null
    return wall.edges.singleOrNull { foot in facesOn(it) }?.let { RimArc(it, wall, foot, surface) }
}

private fun Body.sidesOfRim(arc: RimArc): List<Face> {
    val ends = listOf(arc.edge.startVertex, arc.edge.endVertex)
    return listOf(arc.wall, arc.foot) + ends.flatMap { facesAt[it].orEmpty() }.filter { it.surface is Plane }
}

private fun Body.cutRim(tool: Body, region: Set<Face>, names: Set<FaceName>, radius: Double, fit: Tolerance): Body? {
    val (cut, lumps) = Booleans.subtractSeeingTaken(this, tool, fit).orFail()
    val changed = cut.facesSince(this)
    val face = changed.singleOrNull { it.surface is Torus } ?: return null
    val neighbours = face.edges.flatMapTo(LinkedHashSet()) { cut.facesOn(it) }
    if (lumps.size != 1 || !face.boundsRim(neighbours - face, region, radius, fit)) return null
    val confined = changed.all { it in neighbours } && facesSince(cut).all { it in region }
    val whole = Face(face.surface, face.forward, face.loops, names.first(), names)
    val made = cut.withFaces(mapOf(face to listOf(whole)))
    return made.takeIf { confined && BodyCheck.soundSince(it, listOf(this), fit) }
}

private fun Face.boundsRim(across: Set<Face>, region: Set<Face>, radius: Double, fit: Tolerance): Boolean {
    val torus = surface as Torus
    return abs(torus.minor - radius) <= fit.linear && across.size == region.size &&
        across.mapTo(LinkedHashSet()) { it.name } == region.mapTo(LinkedHashSet()) { it.name }
}
