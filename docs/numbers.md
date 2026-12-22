# Numbers

The rule, how it is met, and where the code does not meet it yet. `AGENTS.md` states the rule in one paragraph; this
document is its detail and its honest status. It is updated in the commit that changes what it describes.

## The rule

- No floating-point artifact reaches a user: no exponent, no run of nines or zeros, no stray last digits.
- A value a user defines is stored as defined, exactly. An approximation may be cached beside it. Replacing a definition
  with a number is an explicit, undoable command.
- Geometric decisions are exact, never a tolerance guess, on input that is exact.
- Every number a user sees goes through the one formatter.
- Results are judged at the project's precision, in decimals, never bit for bit (`decisions.md`, 23).

## How each part is to be met

| Where | Rule | Means |
|---|---|---|
| Values users define: parameters, dimensions, expressions, code literals, snapped positions | Stored as defined, with the evaluated result cached beside it | Decimal literals are exact rationals (0.1 is 1/10); unit factors are exact (1 in = 127/5 mm, 1° = π/180); + − × ÷ stay rational; roots, trigonometry and π stay exact real expressions, evaluated to any precision with a guaranteed bound |
| Resolving a value to a number | Only by an explicit, undoable command | Caches hold approximations beside definitions and never replace them; documents store definitions |
| Numbers shown | Correctly rounded from the exact value or a certified enclosure | One formatter (`Notation`), with unit and precision settings |
| Kernel decisions: side, crossing, coincidence, tangency, order along a curve | Exact on exact input | Floating-point filters that carry their error bound decide almost every case at double speed; the rest are decided exactly (expansion arithmetic for planar predicates, rationals for planes and quadrics, algebraic numbers where quadrics meet) |
| Kernel constructions: intersection points and curves | Defined exactly, evaluated lazily | Each derived entity keeps its definition and a cached approximation with an error bound, refined when a decision needs it |
| Results: volume, area, distance, angle | Exact where a closed form exists; otherwise certified, shown only to the digits that are certain | Closed forms per surface type; certified quadrature elsewhere |
| Meshes and pixels | Approximate by nature; never fed back into the model or shown as numbers | Doubles |
| Imported and scanned data | Inexact by nature: kept as given, its looseness measured and reported, never spread to the rest of the model | Tolerant handling for such data only (`kernel.md` §3, *Loose solids*) |

## Order of work, and where it stands

1. **One formatter, and a test that fails on floating-point artifacts in text users see.** Built.
2. **Exact number types** (`dittocad-numbers`): `BigInt`, `Rational` (two 64-bit integers while they fit), `Real`
   (rational combinations of π^k·√r decided symbolically; anything else evaluated with a certified bound; a comparison
   it cannot settle answers `Undecided`, never a guess). Built.
3. **Parameters, expressions and code on exact numbers.** Built as far as the window: every expression has an exact
   value beside its double where its parts do (`Expression.exactly`), the model keeps each parameter's exact value
   (`ParameterValues.exact`), and the window writes values from it.
4. **The kernel on exact definitions with filtered exact predicates.** Not built, but for the pieces listed below.
5. **Exact and certified mass properties.** Not built.

### What is not met yet

- **Evaluation discards the definition.** `Expression.evaluate` returns a `Quantity` holding a `Double`. Every size
  reaches the kernel as the double nearest what was typed.
- **The kernel computes and decides in doubles.** Points, surfaces and curves are doubles. Whether two points are one,
  whether two faces lie on one surface, which side a point lies, and the order of points along an edge are each a
  comparison against the model resolution (`Tolerance`, 10⁻⁷ mm and 10⁻¹⁰ rad) or a number derived from it.
  `arbitrary-numbers.tsv` lists the named thresholds still to be derived or replaced.
- **Some stored values are doubles.** Sketch points, fixed rotation axes and placements are stored as doubles in the
  document. Changing that is a change of stored representation.
- **Values the app writes back are a double's digits.** A drag's distance, a solved size and a linked offset are
  written as the text of a double, not as what was meant.

### What is exact in the kernel today

- `exact/Predicates`: the sign of an orientation or in-circle test, correct for any doubles, by a floating-point
  filter with a proven bound and expansion arithmetic where the filter cannot decide. Used by the display mesher, the
  regions of a sketch, the checker's test that a flat face's straight edges do not cross, and a few constructions.
- The intersection search counts a cell as holding a crossing only by a proven bound (`design/proven-span-bounds.md`),
  and an `IntersectionCurve`'s cached trace keeps within a proven distance of the curve its two surfaces define.
- `exact/Definitions.kt`, `Coincidence.kt`, `Conic.kt`, `RulingContact.kt` and `Surd.kt` hold exact rational planes,
  cylinders and spheres, whether two of them are one surface, and whether two conics or a cylinder's lines and a
  quadric touch. They are tested (`ExactContactTest`) and nothing else calls them yet: no surface carries an exact
  definition, because none reaches the kernel.

## What cannot be exact

- A point where three curved surfaces meet is an algebraic number, and for B-spline surfaces and tori it has no closed
  form. The most that can be had is a certified enclosure: a box proven to hold the point, refined until the decision
  is settled, and a plain "these cannot be told apart" where it is not.
- A rotation by an arbitrary angle has irrational sines and cosines. The rotation can be kept as its definition (axis
  and exact angle); the rotated coordinates are never rational. Right angles and twelfths of a turn stay exact.
- A file's geometry is inexact as written. A solid read from a file can be made to agree with itself; what the
  writing program's surfaces were cannot be recovered.

## What exact arithmetic costs

Measured (single thread, JVM, arithmetic only, lengths in thousandths of a millimetre):

| Work | `Double` ms | Exact ms |
|---|---:|---:|
| Sum 120,000 lengths | 0.045 | 3.08 |
| 30,000 expressions (a + b/2)·c − d, summed | 0.062 | 4.14 |
| 20,000 dot products of 3-vectors, summed | 0.76 | 4.50 |

An exact operation on small values costs 25 to 40 ns, 6 to 70 times a double's. Parameters, a few hundred a part, can
be exact outright. The kernel cannot take that cost on every operation: its decisions take doubles that carry an error
bound, and exact numbers only where a filter cannot decide. Each decision moved to exact arithmetic ships a counted
test that an edit does no more exact work than the decisions the filter left open.

## What measurement says about the doubles

- Double rounding in the kernel's constructions is 10⁻¹⁶ to 10⁻¹³ mm on parts tens of millimetres across, and does not
  build up: a face moved out and back, each move made on the last result, lies where it lay after the first trip
  after a thousand.
- An edit and its reverse made through the document return the same solid: the part is evaluated from its
  definitions, not from the last result.
- Edges found off their faces by 10⁻⁷ to 10⁻³ mm are not rounding. Nearly all are a file's own edges, as its writer
  fitted them; the rest are curves fitted to a looser accuracy than the model's, and edges that end at a file's loose
  corners.
