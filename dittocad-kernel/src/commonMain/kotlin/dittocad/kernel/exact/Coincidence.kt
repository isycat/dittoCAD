package dittocad.kernel.exact

/** Whether two planes are one point set: their normals parallel, and the other's point on this one. */
internal fun ExactPlane.coincides(other: ExactPlane): Boolean =
    (normal cross other.normal).isZero && (normal dot (other.point - point)).signum == 0

/** Whether two cylinders are one point set: their axes on one line, and their radii the same. */
internal fun ExactCylinder.coincides(other: ExactCylinder): Boolean = radiusSquared.compareTo(other.radiusSquared) == 0 &&
    (axis cross other.axis).isZero &&
    ((other.point - point) cross axis).isZero

/** Whether two spheres are one point set: one centre, one radius. */
internal fun ExactSphere.coincides(other: ExactSphere): Boolean =
    radiusSquared.compareTo(other.radiusSquared) == 0 && (other.centre - centre).isZero
