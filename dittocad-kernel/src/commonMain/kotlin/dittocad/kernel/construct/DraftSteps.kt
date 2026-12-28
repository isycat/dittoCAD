package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import kotlin.math.PI
import kotlin.math.cos

/**
 * A draft of one face that runs smoothly into faces left as they were. Tilted, the face no longer meets such a
 * neighbour smoothly: stretched until they cross again, the two meet at a few degrees and the neighbour is eaten along
 * its whole length, or the face runs on round the corner the neighbour turned. Here the neighbour stays whole and a
 * narrow wall steps from its old edge to the drafted face.
 */
internal class DraftSteps(private val body: Body, private val tolerance: Tolerance) {
    /** Whether the face [name] runs smoothly into a face beside it. */
    fun wanted(name: FaceName): Boolean = body.faceCalled(name)?.hasSmoothNeighbour() == true

    /**
     * Whether the face [name] lies in [made] on the surface it lay on, at the asked angle already: the fillets beside it
     * stay as they are then, since taken off and laid back they could only come out worse.
     */
    fun stands(made: Body, name: FaceName): Boolean {
        val was = body.faceCalled(name)?.surface ?: return false
        return made.faceCalled(name)?.liesOn(was, tolerance) == true
    }

    /**
     * What [laidBack] makes, the same draft with the fillets beside the face following it, which keeps them smooth and
     * needs no wall: null where none is made, or it is unsound or leaves more creases than [made].
     */
    fun followed(made: Body, laidBack: () -> Body?): Body? = try {
        laidBack()?.takeIf {
            it.creasesSince(body).size <= made.creasesSince(body).size && BodyCheck.wholeSince(it, listOf(body), tolerance)
        }
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    /**
     * [body] with [name] drafted between such walls, or null where no such draft is found, or it leaves more creases than
     * [made], the same draft with its neighbours stretched to meet it.
     */
    fun instead(made: Body, name: FaceName, angle: Double, neutral: Frame): Body? {
        val creases = made.creasesSince(body).size
        val stepped = DraftBoolean.draftedOrNull(body, name, angle, neutral, tolerance) ?: return null
        return stepped.takeIf { it.creasesSince(body).size <= creases }
    }

    private fun Face.hasSmoothNeighbour(): Boolean = edges.any { edge ->
        val normal = normalAt(edge.midpoint)
        body.facesOn(edge).any { it !== this && it.normalAt(edge.midpoint).distanceTo(normal) <= SMOOTH_NORMALS }
    }
}

/**
 * This body, [face] of [before] drafted onto [target] by adding and cutting, its faces called what they were: such a
 * face takes a name of the piece added or cut where it lies wholly on that piece's surface, though it is the drafted
 * face, or one beside it, made larger. Whatever is held by a face's name, as a fillet to be laid back, finds it again.
 */
internal fun Body.calledAsBefore(before: Body, face: Face, target: Surface, tolerance: Tolerance): Body {
    val old = before.faces.toSet()
    val made = faces.filter { it !in old && it.name.value.startsWith("${face.name.value}.") }
    val gone = face.edges.flatMap(before::facesOn).distinct().filter { it !== face && faceCalled(it.name) == null }
    val names = LinkedHashMap<Face, Face>()
    if (faceCalled(face.name) == null) made.singleOrNull { it.liesOn(target, tolerance) }?.let { names[it] = face }
    for (was in gone) {
        made.singleOrNull { it !in names && it.liesOn(was.surface, tolerance) && it.looksAs(was) }?.let { names[it] = was }
    }
    if (names.isEmpty()) return this
    return Body(
        faces.map { made ->
            names[made]?.let { Face(made.surface, made.forward, made.loops, it.name, made.origins + it.origins + it.name) } ?: made
        },
    )
}

private fun Face.liesOn(other: Surface, tolerance: Tolerance): Boolean =
    edges.firstOrNull()?.let { surface.coincidesWith(other, tolerance, it.midpoint) } ?: false

/** Whether this face, on the surface [was] lies on, holds the body on the same side of it. */
private fun Face.looksAs(was: Face): Boolean = edges.first().midpoint.let { (normalAt(it) dot was.normalAt(it)) > 0.0 }

/**
 * Whether a bowed edge of the face [name] bows the opposite way to the way it did in [before] between the same two
 * corners: the tilted face crosses the one beside it only on the far side of them, as a face tilted away from a round
 * it ran smoothly into does.
 */
internal fun Body.bowsBack(before: Body, name: FaceName, tolerance: Tolerance): Boolean {
    val now = faceCalled(name)?.edges.orEmpty().filterNot { it.isClosed }.groupBy { besideAt(it, name) }
    return before.faceCalled(name)?.edges.orEmpty().filterNot { it.isClosed }.any { edge ->
        val bow = edge.midpoint - (edge.startVertex.position + edge.endVertex.position) / 2.0
        bow.length > tolerance.linear && now[before.besideAt(edge, name)].orEmpty().any { new ->
            val middle = (new.startVertex.position + new.endVertex.position) / 2.0
            new.joins(edge, tolerance) && ((new.midpoint - middle) dot bow) < 0.0
        }
    }
}

/** Whether this edge and [other] run between the same two corners, either way round. */
private fun Edge.joins(other: Edge, tolerance: Tolerance): Boolean {
    val (from, to) = other.startVertex.position to other.endVertex.position
    return listOf(startVertex.position to endVertex.position, endVertex.position to startVertex.position).any { (a, b) ->
        a.distanceTo(from) <= tolerance.linear && b.distanceTo(to) <= tolerance.linear
    }
}

/** The name of the face on the other side of [edge] of the one called [name]. */
private fun Body.besideAt(edge: Edge, name: FaceName): FaceName? = facesOn(edge).firstOrNull { it.name != name }?.name

/** The edges this body has and [before] has not where two faces meet at more than half a degree and less than ten. */
internal fun Body.creasesSince(before: Body, among: (List<Face>) -> Boolean = { true }): List<Edge> {
    val degree = PI / 180.0
    val least = 0.5
    val most = 10.0
    val shallow = cos(most * degree)..cos(least * degree)
    // An edge new to the body lies between faces new to it.
    return facesSince(before).flatMap { it.edges }.distinct().filterNot { before.holds(it) }.filter { edge ->
        val faces = facesOn(edge)
        faces.size == 2 && among(faces) && edge.midpoint.let { faces[0].normalAt(it) dot faces[1].normalAt(it) } in shallow
    }
}
