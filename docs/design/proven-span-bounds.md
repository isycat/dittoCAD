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

## As built (stage 2)

- **Bounds that come to the derivatives.** Leibniz' recursion bounds each part of a sum alone and does not come to the
  derivative as a span of a rational patch is halved. Each derivative of S is instead bounded as its middle's value s
  and how far it lies off that: W (S_u − s_u) = N_u − s_u W − W_u (S − S₀), with N = P − S₀ W, and likewise to the
  second order, each the polynomial N's and W's derivatives make less s times W's, of no higher degree than the patch
  (`BernsteinPatch`, `Numerators`), and what the lower orders bring, over W's least. Every term comes to nothing as a
  piece is halved, so a bound comes to the derivative itself. No polynomial products are worked: forming the quotient's
  own numerators (S_u = (N_u W − N W_u) / W² and so on) cost each piece of a 6 by 11 rational span polynomials of
  degrees 18 by 33.
- **Signed bends.** Each principal curvature is bounded as an interval, signed along the surface's normal, so that an
  offset reads κ / (1 − d κ) at an end of each interval and is without bound only where 1 − d κ crosses nothing.
- **Stretch in the metric's own scale.** The least stretch is taken through J's Cholesky factor R at the middle, so a
  bound is as tight however unlike the two columns' lengths: the first form is at least |R w|² (1 − r)² over the piece,
  r the most J differs from its middle's carried by R⁻¹. The bend is the larger eigenvalue of the middle's signed second
  form in y = R w plus the most it can differ over the piece (Weyl), over (1 − r)². The least and most stretch are
  each the tighter of (1 ∓ r)² and 1 ∓ the most the whole first form differs from its middle's, carried by its inverse.
- **Forms whole where the weight is one.** A span of one weight throughout has E, F, G and the second form's
  numerators S_ab · (S_u × S_v) as polynomials of its own points, so their spread over a piece is read whole: on a
  twisted surface the parts of a sum that cancel are not each bounded alone (the twisted bar's move took 4.8 s without
  it and about 2.2 s with it). A rational span bounds the first form from each derivative's spread along the other's
  way, and the turn of the normal against each second derivative split along and off the middle's normal.
- **Poles.** A side within the precision of one point is factored (S − P = (v − v₀) T); the factored bound and the plain
  one are both worked and the smaller kept. A piece touching the pole has no bound and is halved towards it, along v,
  until it is no wider than the precision.
- **Pieces made lazily.** Each span's root piece is made the first time a search reaches the span, and a piece's halves
  only when a search asks of it more than its own bound answers. A piece is settled where its bound is no more than
  `LOOSEST` (1.25) times the sharpest bend found at its middle and corners, and those no further apart than that leaves
  room for, both up to a bend that turns the whole surface under a radian. A search halves no piece no wider than its
  reach, reads the more sharply bent half first and passes over a half that cannot raise what it found, and takes of
  each piece no more than its own bound. An offset reads the same pieces, each bend κ as κ / (1 − d κ) and each box
  as within d.

## As built (stage 3, B-spline against a plane, cylinder or sphere)

Where a B-spline meets a quadric, the curve is where one polynomial is nought: F(u, v) = W² q(S(u, v)), q the quadric's
implicit value (a plane's height, a round one's squared distance from its axis or centre less its radius squared), its
Bernstein coefficients over each span made exactly from pairs of the span's weighted points (`SplineQuadricBends`).

- **The level curve's bend.** In y = R w, R the Cholesky factor of the metric at a piece's middle, the curve F = 0 bends
  by at most |F_yy| / |∇_y F|: the largest eigenvalue of F's second derivatives' sizes in y (each from its Bernstein
  coefficients' differences, carried by R⁻¹) over the gradient at the middle less that times the piece's reach in y.
  Near the curve F's second derivatives are the two surfaces' second forms less each other's, so where the two lie
  nearly flush both numerator and gradient are small together, and the bound is near the curve's own bend.
- **Carried to the surface.** With r the most J R⁻¹ differs from the middle's isometry over the piece, the surface
  curve bends by at most ((1 + r) κ_y + |S_yy|) / (1 − r)², |S_yy| over unit directions from the second derivatives'
  bounds. No bound where the gradient may come to nothing: there the surfaces touch, and the bends added are asked.
- **Pieces.** A piece whose coefficients are all of one sign holds none of the curve and is passed over. A search
  halves a piece while its bound is more than the step needs and it is wider than half the reach, F's coefficients
  halved with the patch; rounding is carried as each coefficient's error, from the largest form of two points.
- **Where it is read.** `Meeting.bendBetween` asks it first for each step, and `Marcher.shortEnough` for each length
  tried; the bends added are asked only where it gives no bound. A flush bore about a pin is walked in as many steps
  at a quarter of a degree as at two (`FlushBoreStepsTest`).

## Order of work

1. Bézier form of each span, and proven derivative bounds of S to the third order (with tests against dense
   evaluation: every bound at least what any point gives, and within a small factor of it).
2. The least stretch with halving, poles by factoring, folds said; the proven bend per patch in a box tree.
   `SurfaceBends.bound` and `fits` read it; the sampled spread and its margin go.
3. The bend along a direction and its change within a step; `Marcher.step` and `Meeting.bendBetween` prove steps
   from the two surfaces' signed bends (PERF-66).

Each step keeps every trace and Boolean result at the project's precision; kernel gate and face recount pass; counted
tests show the work per step does not grow with the surface's size or the angle two surfaces cross at.
