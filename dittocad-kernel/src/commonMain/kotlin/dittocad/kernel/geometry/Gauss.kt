package dittocad.kernel.geometry

// Five-point Gauss-Legendre nodes and weights on [-1, 1]: exact for polynomials up to degree 9, as x y' is for a quintic.
internal val GAUSS: List<Pair<Double, Double>> = listOf(
    0.0 to 128.0 / 225,
    -0.5384693101056831 to 0.4786286704993665,
    0.5384693101056831 to 0.4786286704993665,
    -0.9061798459386640 to 0.2369268850561891,
    0.9061798459386640 to 0.2369268850561891,
)
