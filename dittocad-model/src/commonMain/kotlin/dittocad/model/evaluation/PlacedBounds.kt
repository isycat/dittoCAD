package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body

/**
 * The solid this body is read through: the one it was moved rigidly from, where it was ([Body.motion]), whose faces
 * and their work every placement of it shares; else this body.
 */
fun Body.solidRead(): Body = motion?.source ?: this

/**
 * About this body: its solid's box ([solidRead]) carried by the move that placed it, never a surface or curve of it
 * moved to find it (the front suspension's open moved 20,531 and copied 4,501 nets for its boxes, 2026-12-02).
 */
fun Body.placedBounds(): Aabb = motion?.let { moved -> Interference.placedBox(moved.source.bounds, moved.transform) } ?: bounds

/** The move that placed this body where it stands from its solid ([solidRead]): none where it was not moved. */
fun Body.movedBy(): Transform = motion?.transform ?: Transform.IDENTITY
