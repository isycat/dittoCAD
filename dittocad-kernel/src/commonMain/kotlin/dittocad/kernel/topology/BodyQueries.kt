package dittocad.kernel.topology

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** Ray directions with no simple relation to model axes, tried in turn until a ray meets faces only in their interior. */
private val RAY_DIRECTIONS = listOf(
    Vec3(0.5773, 0.2113, 0.7887),
    Vec3(-0.3119, 0.8423, 0.4397),
    Vec3(0.7071, -0.4539, 0.5419),
    Vec3(-0.6389, -0.5413, 0.5463),
    Vec3(0.1537, 0.9221, -0.3551),
    Vec3(0.8831, 0.2711, -0.3827),
    Vec3(-0.2293, -0.7001, -0.6763),
    Vec3(0.4139, -0.2977, -0.8603),
).map(Vec3::normalized)

/** Whether [p] lies inside this solid, on its boundary or outside it. */
fun Body.locate(p: Vec3, tolerance: Tolerance): Containment {
    if (isEmpty || !bounds.contains(p, tolerance.linear)) return Containment.OUTSIDE
    val onBoundary = faceTree.holding(p, tolerance.linear).map(faces::get).any { face ->
        face.bounds.contains(p, tolerance.linear) &&
            abs(face.surface.signedDistance(p)) <= tolerance.linear &&
            face.locate(p, tolerance) != Containment.OUTSIDE
    }
    if (onBoundary) return Containment.BOUNDARY
    val crossings = RAY_DIRECTIONS.firstNotNullOfOrNull { rayCrossings(p, it, tolerance) }
        ?: fail(FailureKind.UNCLASSIFIABLE_REGION, "every test ray from the point grazes an edge or a surface", at = listOf(p))
    return if (crossings % 2 == 1) Containment.INSIDE else Containment.OUTSIDE
}

/** How many faces the ray from [p] passes through, or null when it grazes an edge or a surface and proves nothing. */
private fun Body.rayCrossings(p: Vec3, direction: Vec3, tolerance: Tolerance): Int? {
    val reach = bounds.size.length + p.distanceTo(bounds.center) + 1.0
    val ray = Line(p, direction)
    return faceTree.meeting(p, direction, reach, tolerance.linear).map(faces::get).sumOf { face ->
        face.rayHits(ray, reach, tolerance)
            ?: return null
    }
}

/** How many times [ray] passes through this face's interior, or null when it touches the boundary or grazes. */
private fun Face.rayHits(ray: Line, reach: Double, tolerance: Tolerance): Int? {
    val contact = curveSurfaceContact(ray, 0.0, reach, surface, tolerance)
    if (contact.liesOnSurface) return null
    val hits = contact.parameters.map(ray::point)
        .filter { bounds.contains(it, tolerance.linear) }
        .map { it to locate(it, tolerance) }
        .filter { it.second != Containment.OUTSIDE }
    val grazing = hits.any { (hit, _) -> abs(surface.normal(surface.parameters(hit)) dot ray.direction) <= GRAZING }
    return if (grazing || hits.any { it.second == Containment.BOUNDARY }) null else hits.size
}

private const val GRAZING = 1e-9
