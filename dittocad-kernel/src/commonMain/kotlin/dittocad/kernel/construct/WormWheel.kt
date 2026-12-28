package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

internal class WormWheel(
    private val teeth: WormTeeth,
    private val count: Int,
    private val width: Double,
    private val tolerance: Tolerance,
) {
    private val pitch = teeth.module * count / 2
    private val distance = pitch + teeth.pitchRadius
    private val rise = teeth.lead / TWO_PI
    private val slope = tan(teeth.pressureAngle)
    private val step = TWO_PI / count
    private val tool = teeth.pitchRadius + Gears.DEDENDUM * teeth.module
    private val throat = teeth.pitchRadius - Gears.ADDENDUM * teeth.module

    fun body(name: String): Body {
        if (pitch <= Gears.DEDENDUM * teeth.module + tolerance.linear) badWorm("the hob reaches the wheel axis")
        if (width / 2 >= throat - tolerance.linear) badWorm("the wheel extends beyond the throat of the worm")
        return WheelSkin(width, count, ::section).body(name)
    }

    private fun section(z: Double): List<WheelCurve> {
        val front = Roll(z)
        val back = Roll(-z)
        val crown = step - back.end
        if ((crown - front.end) * front.tip <= tolerance.linear) badWorm("the flanks leave no crest on the worm wheel")
        return listOf(
            circular(z, front.root, -back.start, front.start),
            front.relieved(),
            front.flank(),
            circular(z, front.tip, front.end, crown),
        )
    }

    private fun circular(z: Double, radius: Double, from: Double, to: Double) = WheelCurve { u ->
        val angle = from + (to - from) * u
        Vec3(radius, 0.0, z).aroundZ(angle) to Vec3(0.0, radius * (to - from), 0.0).aroundZ(angle)
    }

    // At wheel turn phi the cutter flank at height z lies at y = g(x) + pitch * phi.
    private inner class Roll(private val z: Double) {
        val root = distance - sqrt(tool * tool - z * z)
        val tip = distance - sqrt(throat * throat - z * z)
        val start = g(root) / pitch

        init {
            if (root >= pitch - tolerance.linear) folded()
            regular(root, pitch)
            regular(pitch, tip)
            val extent = sqrt((tip - root) * (tip + root))
            // The other end of the cutter cannot overtake the flank if even the point at y=0 clears it.
            val riseToTip = min(g(tip) - g(root), (tip - root) * k(root))
            if (extent - pitch * atan2(extent, root) >= riseToTip) folded()
        }

        private val finish = atTip()
        val end = atan2(contact(finish), finish) + (g(finish) - contact(finish)) / pitch

        private fun g(x: Double): Double {
            val d = distance - x
            return rise * atan2(z, d) + teeth.halfThickness(hypot(d, z))
        }

        private fun k(x: Double): Double {
            val d = distance - x
            val radius = hypot(d, z)
            return (slope * d + rise * z / radius) / radius
        }

        private fun bend(x: Double): Double {
            val d = distance - x
            val radius = hypot(d, z)
            return (2 * rise * z * d / radius - slope * z * z) / (radius * radius * radius)
        }

        // At fixed wheel radius the angle atan2(y,x) - (y-g(x))/pitch is stationary at x + y*g'(x) = pitch.
        private fun contact(x: Double) = (pitch - x) / k(x)

        private fun leastSlope(a: Double, b: Double): Double {
            val d = distance - b
            val radius = hypot(d, z)
            val far = if (rise * z < 0.0) radius else hypot(distance - a, z)
            return slope * d / radius + rise * z / (far * far)
        }

        // The largest value that (pitch-x)² k'(x)/k(x) can reach between a and b on one side of the pitch circle.
        private fun bending(a: Double, b: Double, low: Double): Double {
            val near = hypot(distance - b, z)
            val far = hypot(distance - a, z)
            val side = if (rise * z < 0.0) (distance - b) / near else (distance - a) / far
            val change = 2 * rise * z * side - slope * z * z
            val reach = max(pitch - a, b - pitch)
            if (change >= 0.0) return reach * reach * change / (low * near * near * near)
            val high = slope * (distance - a) / far + rise * z / (if (rise * z < 0.0) far * far else near * near)
            val least = max(a - pitch, pitch - b)
            return least * least * change / (high * far * far * far)
        }

        // Bound the derivative of (x² + contact(x)²)/2 to exclude a folded flank.
        private fun regular(a: Double, b: Double) {
            val low = leastSlope(a, b)
            if (low <= 0.0) folded()
            if (a * low * low > pitch - a + bending(a, b, low)) return
            val mid = (a + b) / 2
            val y = contact(mid)
            if (mid * k(mid) <= y * (1 + y * bend(mid)) || mid <= a || mid >= b) folded()
            regular(a, mid)
            regular(mid, b)
        }

        private fun atTip(): Double {
            var a = pitch
            var b = tip
            while (true) {
                val x = (a + b) / 2
                if (x == a || x == b) return x
                if (hypot(x, contact(x)) < tip) a = x else b = x
            }
        }

        // The hob crest rolls the root out to the point where its flank takes over.
        fun relieved() = WheelCurve { u ->
            val y = contact(root)
            placed(root, y * u, 0.0, y)
        }

        fun flank() = WheelCurve { u ->
            val dx = finish - root
            val x = root + u * dx
            val y = contact(x)
            val dy = -(1 + y * bend(x)) * dx / k(x)
            placed(x, y, dx, dy)
        }

        private fun placed(x: Double, y: Double, dx: Double, dy: Double): Pair<Vec3, Vec3> {
            val angle = (g(x) - y) / pitch
            val rate = (k(x) * dx - dy) / pitch
            return Vec3(x, y, z).aroundZ(angle) to Vec3(dx - y * rate, dy + x * rate, 0.0).aroundZ(angle)
        }

        private fun folded(): Nothing = fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the hob needs an undercut or a second contact on this wheel",
            remedy = "check the wheel tooth count and width against the lead and pressure angle",
        )
    }
}

internal fun interface WheelCurve {
    fun evaluate(u: Double): Pair<Vec3, Vec3>
}
