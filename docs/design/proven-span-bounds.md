# Proven bounds over a B-spline surface's spans

Tasks: PERF-59 (the bend bound found once a piece, proven) and PERF-66 (a bore and its pin traced in steps as long as
their curve's own bend). Decided in [decisions.md](../decisions.md), 2026-11-26: proven, not measured.

## Why

A trace proves each step from how sharply the two surfaces bend near it. For a B-spline that bound is sampled today
(`SurfaceBends`: the sharpest bend among a spread of points, and half as much again): measured, not proven, and a
search of a tree at every step. Where a bore holds a pin nearly flush, the step is proven from the two bends added,
(κ₁ + κ₂) / sin θ, though the two cancel along the curve: 5,000 to 12,000 steps a curve on the RC buggy where the
curve's own curvature asks a few dozen.

## What is bounded

Each knot span of the surface is one rational polynomial patch. Written in Bézier form (each interior knot inserted to
its degree, in homogeneous coordinates), its numerator N(u, v) and weight W(u, v) are Bernstein polynomials whose
coefficients bound them: a Bernstein sum lies within the hull of its coefficients.

1. **Derivatives of N and W.** The coefficients of ∂ᵃᵤ∂ᵇᵥ N are forward differences of the control points, times
   p!/(p−a)! · q!/(q−b)! / (Δuᵃ Δvᵇ). The largest norm among them bounds the derivative over the span. W's least
   coefficient bounds W from below (weights positive).
2. **Derivatives of S = N / W.** From S W = N by Leibniz' rule: S⁽ᵅ⁾ = (N⁽ᵅ⁾ − Σ_{β<α} C(α,β) S⁽ᵝ⁾ W⁽ᵅ⁻ᵝ⁾) / W, each
   bounded in turn from those before it. N is first moved by the span's middle point times W, so S's own bound is
   how far the patch reaches from it, not how far it is from the origin. Orders up to three.
3. **How little the patch stretches its parameters.** The least singular value of the Jacobian J = [S_u S_v] over
   the span is at least its value at the middle less the most J can differ from it there, |J(x) − J(c)| ≤ (M_uu |Δu|
   + M_uv |Δv|, M_uv |Δu| + M_vv |Δv|). Where that is not positive the patch is halved (de Casteljau, exact), and
   each half bounded again.
4. **The bend.** The principal curvatures within a (part of a) span are at most Λ / σ², Λ the larger eigenvalue of
   [[M_uu, M_uv], [M_uv, M_vv]] and σ the least stretch. Within reach of a point, the largest over the patches
   whose hulls lie that near: one bound per patch, worked out once with the surface's shape and shared by its copies.
5. **How the bend along a direction changes.** The normal curvature along a direction, h = tᵀ H t of the distance's
   Hessian, changes along a step by at most the third derivatives' and the turning normal's share, both bounded over
   the patch from 1 to 4; and with the direction, by 2 κ per radian. PERF-66 proves a step from the two surfaces'
   h with their signs: the curve's curvature is √(h₁² + h₂² − 2 cos θ h₁ h₂) / sin θ, which stays small where the
   two bend alike, as a pin in its bore does.

## Pinched and degenerate spans

Halving does not end at a point where J loses rank: a pole, where a side of the net closes to a point, or a fold.
These are handled, not given up at:

- **A side closing to a point** (S(u, v₀) = P for every u): S − P = (v − v₀) T(u, v), T a polynomial of one degree
  less in v, found exactly from the Bézier coefficients. The unit normal and the curvatures are worked from T, whose
  Jacobian [T_u, T + (v − v₀) T_v] keeps its rank at the pole where the surface is smooth there: the factor v − v₀
  cancels from the normal and from both forms' ratio.
- **A fold or a cusp** (J losing rank inside the span, the surface not smooth there): the bend has no bound there,
  as a crease has none. It is said so, and the patch's box marks where: a trace stops at it as at a crease, and the
  search is told the surface folds there.

## Order of work

1. Bézier form of each span, and proven derivative bounds of S to the third order (with tests against dense
   evaluation: every bound at least what any point gives, and within a small factor of it).
2. The least stretch with halving, poles by factoring, folds said; the proven bend per patch in a box tree.
   `SurfaceBends.bound` and `fits` read it; the sampled spread and its margin go.
3. The bend along a direction and its change within a step; `Marcher.step` and `Meeting.bendBetween` prove steps
   from the two surfaces' signed bends (PERF-66).

Each step keeps every trace and Boolean result at the project's precision; kernel gate and face recount pass; counted
tests show the work per step does not grow with the surface's size or the angle two surfaces cross at.
