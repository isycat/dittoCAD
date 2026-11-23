# Local corner re-solve (design note)

Status, 2026-11-16: the narrow cases are built: CornerSplits (one corner of four faces becomes two), EdgeCollapses
(its reverse), EdgeFlips/EdgeMerges, and TouchingCorners (corners on the curves two faces touch along, with
the seams between pieces of one surface). This note covers what those cannot do, and how to add it as a
fallback only for moves refused today.

## What is left

1. **One corner becoming three or more.** Ecrou H M8 moved in: a chamfer circle that touched a flat at the seam
   between its two halves now crosses the flat. The vertex (top, cone, flat half A, flat half B) becomes three:
   (top, cone, A) and (top, cone, B) where the circle crosses the flat, and (top, A, B) at the seam's top end. It
   also gains two new edges, top/A and top/B. CornerSplits makes only two.
2. **Faces merging across a corner.** The nut's top moved out was handled in 061bc12 by keeping the cone's pieces
   apart with a seam. A corner that sinks into a wall along the wall's whole height, its column ending on a face
   flush with the wall's foot, is built (`CornerSinks`): the wall's pieces and the top's pieces either side of it
   merge. Its reverse, a corner coming out of a wall and parting it, is built too (`CornerParts`), so such a move
   goes back. A corner that sinks only part of the wall's height, or into a wall with no face flush at its foot (the
   moved face then splits in two), is not built yet.
3. **Vis CLX cross recess.** A moving face and a staying face on one surface meet at a corner alone (partedAt). Moved
   apart, the step between them needs a new face, or the move goes only where the two run on as one. This is
   refused by name today.

## Approach: re-intersect locally, then rebuild the corner

For a vertex `v` that today ends in "do not meet at one point" or "could not be split in two":

1. **Neighbourhood.** Take the faces at `v`, F1..Fn in order round it, and the edges between them. Take a radius
   `r` from the move and the shortest edge at `v`: `r = min(edge lengths)/2`, at least `100 * |d|`.
2. **Local arrangement.** For each pair of consecutive faces Fi/Fi+1, the moved edge curve already comes from
   `moved(edge)`, as it does today. For each pair of non-consecutive faces Fi/Fj whose moved surfaces now meet
   inside the ball (`r` around the moved estimate), trace their intersection, clipped to the ball. The kernel's
   `intersect(...)` with a region does this. Pieces of one surface are paired by a seam plane instead (see
   below).
3. **Material sides.** Each face keeps its material side: a point just inside the body near `v` is inside every
   moved half-space of the faces at `v` (convex corner) or outside, per the original corner's sign. Classify every
   piece of every local intersection curve as on the boundary or not, by testing a point just off it against the
   other faces' half-spaces. This is the Boolean idea restricted to the ball.
4. **Rebuild.** The boundary pieces of the curves and their endpoints give the new local vertices and edges. Each old
   edge at `v` keeps its far end and gets a new near end, the endpoint on its own curve. New edges join new
   vertices. Faces keep their names. A face whose boundary in the ball vanishes leaves the corner, which is the
   merging case.
5. **Seams between pieces of one surface** (the Ecrou flat halves, the cone pieces): the seam edge's curve stays
   where it is, or is offset with the surface. Where it crosses the new local boundary, that point is a vertex
   (the seam's new end). That is the third corner in the Ecrou case.

## Where it plugs in

- In `Resurfacing.change()`, as the last resort before refusing: when CornerSplits refuses, or `unmet` has a corner
  of more than four faces, try `LocalCorners(body, vertex, move).result()`. Nothing that passes today changes.
- It builds the new local topology on the *unmoved* body, as CornerSplits does: the new vertices stand where the
  arrangement found them, and the next level places them again on the moved surfaces and checks the body.

## Verification

- Rebuilt synthetic solids, compared on volume (1e-9 relative), face names, and `assertMovesBack`:
  - a hex nut whose chamfer circle touches its flats, moved in and out (ChamferedNutTest);
  - the same nut with each flat in two halves split at the touching point (the Ecrou case);
  - a cross recess with flanks in two pieces (the Vis CLX case);
  - a block whose top's corner meets three faces that all part under the move.
- The Wabeco move audit with the move-back check: no move that passes today may be refused or wrong after it.
- Pushed in steps, each green: (1) three-corner split for split flats; (2) merging; (3) the cross recess.

## Risks

- A local arrangement is a small Boolean: tolerance near tangencies, where corners come together only to about
  the square root of the resolution (seen in EdgeCollapses), needs the same allowance.
- Bodies that pass BodyCheck but are wrong: every step is gated on the move-back check, not only on BodyCheck.
