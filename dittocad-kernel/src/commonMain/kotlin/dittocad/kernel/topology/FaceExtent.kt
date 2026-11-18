package dittocad.kernel.topology

import dittocad.kernel.geometry.ARC_PER_CHORD
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3

/**
 * A box holding the whole face: its bounds, or for a pipe's face those grown by its widest ball, and for a set-back
 * corner's its patch's own box. A file's face whose edges stray off its surface reaches that much past them
 * ([Face.reach]): a cylinder's fitted edges 1.6 µm inside its bulge leave the bulge outside their box.
 */
internal fun extentOf(face: Face): Aabb = with(face) {
    when (val shape = surface) {
        is Plane, is Cylinder, is Cone, is Ruled, is Sphere, is Torus, is BSplineSurface, is OffsetSurface ->
            reach.takeIf { it > 0.0 }?.let(bounds::grown) ?: bounds
        is Pipe -> {
            val widest = edges.flatMap { edge -> listOf(edge.start, edge.end, (edge.start + edge.end) / 2).map(edge.curve::point) }
                .maxOf { shape.radiusAt(shape.spine.parameter(it)) }
            val swollen = Vec3(widest, widest, widest).let { swell -> Aabb(bounds.min - swell * 2.0, bounds.max + swell * 2.0) }
            pipeBox(shape)?.intersection(swollen) ?: swollen
        }
        is SetbackPatch -> shape.box
    }
}

/**
 * A box holding a pipe's face: each of its points lies on the ball about the spine at its u, so within the spine's box
 * over the face's span of u grown by the widest ball there. The spine's box is that of points along it, each piece
 * grown by as far as an arc bending no more than the spine does strays from its chord. The box of the face's edges
 * grown by twice its widest ball holds it too, but reaches across to faces of other pipes beside it: a rim's eased
 * fillet at one end of an edge and the one at its other end, a shell's hollow moved in under both, have boxes that met
 * and were searched for curves where their surfaces carried on past the faces touch. Null round a closed spine or one
 * of unknown bend.
 */
private fun Face.pipeBox(pipe: Pipe): Aabb? {
    val spine = pipe.spine
    val bend = spine.curvatureBound()
    if (spine.period != null || !bend.isFinite()) return null
    val us = edges.flatMap { edge ->
        (0..PIPE_EDGE_SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / PIPE_EDGE_SAMPLES) }
    }
        .map { pipe.parameters(it).x }
    val (from, to) = us.min() to us.max()
    val along = (0..PIPE_SPINE_SAMPLES).map { spine.point(from + (to - from) * it / PIPE_SPINE_SAMPLES) }
    val stray = along.zipWithNext().maxOf { (a, b) -> (a.distanceTo(b) * ARC_PER_CHORD).let { bend * it * it / 8 } }
    val widest = maxOf(pipe.radiusAt(from), pipe.radiusAt(to), pipe.law?.largest ?: 0.0)
    return Aabb.of(along).grown(widest + stray)
}

/** Points along each edge of a pipe's face its span of u is taken over, and along the spine over that span. */
private const val PIPE_EDGE_SAMPLES = 8
private const val PIPE_SPINE_SAMPLES = 32
