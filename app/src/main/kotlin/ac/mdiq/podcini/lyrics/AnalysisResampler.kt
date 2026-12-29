package ac.mdiq.podcini.lyrics

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** Windowed-sinc conversion for the 16 kHz acoustic models. Lookahead preserves the sample time. */
internal class AnalysisResampler(private val inputRate: Int, private val emit: (Float) -> Unit) {
    private val cutoff = minOf(1.0, 16000.0 / inputRate) * 0.97
    private val radius = ceil(16 / cutoff).toInt()
    private val taps = 2 * radius
    private val filters = Array(256) { phase ->
        val coefficients = DoubleArray(taps) { tap ->
            val x = tap - radius + 1 - phase / 256.0
            val window = 0.42 + 0.5 * cos(PI * x / radius) + 0.08 * cos(2 * PI * x / radius)
            window * if (x == 0.0) cutoff else sin(PI * x * cutoff) / (PI * x)
        }
        val gain = coefficients.sum()
        FloatArray(taps) { (coefficients[it] / gain).toFloat() }
    }
    private val ring = FloatArray(Integer.highestOneBit(taps) * 2)
    private val mask = ring.lastIndex
    private var inputCount = 0L
    private var position = 0L

    fun push(value: Float) {
        if (inputRate == 16000) { emit(value); return }
        ring[inputCount.toInt() and mask] = value
        inputCount++
        while (position / 16000 + radius < inputCount) {
            val center = position / 16000
            val coefficients = filters[((position % 16000) * 256 / 16000).toInt()]
            var index = (center - radius + 1).toInt()
            var sum = 0f
            for (coefficient in coefficients) sum += coefficient * ring[index++ and mask]
            emit(sum)
            position += inputRate
        }
    }

    fun finish() {
        if (inputRate != 16000) repeat(radius) { push(0f) }
    }
}
