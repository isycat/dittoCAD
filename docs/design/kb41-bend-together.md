# Steps along nearly flush surfaces: the relative bend bound

Where two surfaces meet nearly flush (crossing sine s well under one), the walk along their meeting proves each step
by bounding the curve's curvature over the step (`Meeting.bendBetween`, `Marcher.shortEnough`). Bounded from each
surface's sharpest bend alone, the curvature bound is about (|A| + |B|) / s, so steps are about PIECE_BEND · s / |A|
long and their count grows as 1 / s: a fillet's centre path between two offset B-splines crossing at 1e-3 to 1e-5 took
20,052 steps.

## The bound

Let f and g be the two surfaces' signed distances, A = ∇²f and B = ∇²g their Hessians, σ the sign that makes the two
gradients agree, and t the curve's unit tangent. Along the curve f = g = 0, so tᵀAt + n_a·κ = 0 and tᵀBt + n_b·κ = 0.
Split κ into its part along n_a and the part across it; with D = A − σB,

    |κ|² s² ≤ (tᵀDt)² + 2 |A| |B| s².

D is what makes the curve bend more than the surfaces do: tᵀDt is the difference of the two normal curvatures along
the curve. Where the surfaces are nearly flush it is small, and the bound gives curvature about |tᵀDt| / s + √(2|A||B|).

Over an arc of length a starting at the point x₀ along t₀, with the tangent within m of t₀:

- tᵀDt ≤ |t₀ᵀD₀t₀| + 2 |D₀t₀| m + ‖D₀‖ m² + E_a + E_b, where E is how far a surface's Hessian moves over the arc;
- the sine falls by at most a · (|D₀t₀| + ‖D₀‖ m + E + |A| (|n_a − σn_b| + a (|A| + |B|))).

m is found by the fixpoint `turnAlong` uses: m ↦ a · κ(m), from 0, until it settles under PIECE_BEND or is proven not
to. Steps proven this way grow as √s, not s.

## The spread E

E bounds ‖H(x) − H(x₀)‖_F over every x a path of length a can reach along the surface (or an offset of it) from x₀
while its tangent stays within PIECE_BEND of t₀.

- The surface is read in an orthonormal chart w of its tangent plane at x₀ (u − u₀ = L w, L from Gram–Schmidt of S_u,
  S_v), so uneven parameter stretch does not inflate the bound.
- The parameter box the path can reach is found from the rows of the map from a step in space to a step in the chart,
  grown by doubling until the box holds every point a path can reach from inside it.
- Over the box, the base's third derivatives (and their part along the normal) are bounded by its Bézier pieces cut to
  the box (`SpanPatch.within`, `bounds`).
- The Hessian of the distance to the sheet at offset d is built from the chart's metric, second form and the offset's
  carried form (I + d T)⁻¹. Its change over the box is bounded in the centred (mean-value) form: each chart derivative
  of the Hessian is computed by the product rule in ball arithmetic (`Near`, `NearVec`, `NearMatrix`, `NearSquare`,
  rounding included), and E = Σ_k sup|∂_k H| · width_k.
- A box crossing a knot line where the surface is not twice smooth (multiplicity above degree − 2) has no bound; the
  step falls back to the sharpest-bend proof.

## Where it is used

Below `Marcher.NEARLY_TOUCHING`, in `Marcher.shortEnough` (a step proven here is taken) and in `Meeting.bendBetween`
(the piece's curvature certificate). Where the old proof cannot pass a step at all (`sharpestCannot`: the surfaces'
own bends already turn the curve past PIECE_BEND over the sine) it is skipped. The longest arc proven from a point and
its curvature are kept on the point (`OnSheets.provenArc`).

## Measured

- Round met by a level, sine 1/20 to 1/160: 142 to 280 steps (1,054 to 8,430 before). Test `NearlyFlushStepsTest`.
- The spread holds against the Hessian measured along paths on a bicubic bump and its offset. Test `BendHeldTest`.
- Féltengely face10|face12 create: centre path 20,052 to about 1,500 steps, same volume; 4.8 s to 2.5–2.9 s. Still
  failing the instant bar.

## Left

- The spread is 3–5 times the true change, most of it from the normal's third-derivative terms; a tighter form of
  those would lengthen steps further.
- Boxes crossing a C¹ knot line fall back; one-sided Hessians on each side would keep them.
- What remains of the Féltengely create is mass properties and foot searches onto the traced centre path
  (`IntersectionCurve.nearestTo`, `Pipe.parameters`), both growing with the path's knots.
