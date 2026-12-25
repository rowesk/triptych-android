package info.rowesk.triptych

import kotlin.math.*

// Soft tie-breakers, never rejection criteria. Work on the same pixels used
// for MobileNet, with no extra decode or full-resolution image buffer.
internal data class Composition(
    val clipping: Double = 0.0, val range: Double = 0.0, val edgePull: Double = 0.0,
    val separation: Double = 0.0, val placement: Double = 0.0, val warmth: Double = 0.0
) {
    val score get() = .22*range + .19*separation + .12*placement - .57*clipping - .28*edgePull

    companion object {
        fun measure(rgb: IntArray, side: Int): Composition {
            require(side >= 16 && rgb.size == side*side)
            val light = IntArray(rgb.size)
            val histogram = IntArray(256)
            var warm = 0.0
            for (i in rgb.indices) {
                val c = rgb[i]
                val r = c shr 16 and 255
                val g = c shr 8 and 255
                val b = c and 255
                light[i] = (77*r + 150*g + 29*b) shr 8
                histogram[light[i]]++
                warm += r - b
            }
            fun percentile(percent: Int): Int {
                var count = 0
                for (i in histogram.indices) {
                    count += histogram[i]
                    if (count*100 >= percent*rgb.size) return i
                }
                return 255
            }
            val range = ((percentile(95)-percentile(5)-45)/135.0).coerceIn(0.0,1.0)
            val blown = (250..255).sumOf { histogram[it] }.toDouble()/rgb.size
            val crushed = (0..5).sumOf { histogram[it] }.toDouble()/rgb.size
            // Preserve silhouettes and intentionally dark evenings.
            val clipping = (max(0.0,blown-.04)*3 + max(0.0,crushed-.18)*1.5).coerceAtMost(1.0)
            val cells = DoubleArray(64)
            var total = 0.0
            var border = 0.0
            for (y in 1 until side-1) for (x in 1 until side-1) {
                val i = y*side+x
                val edge = (abs(light[i+1]-light[i-1])+abs(light[i+side]-light[i-side])-12).coerceIn(0,110)
                val cell = (y*8/side)*8 + x*8/side
                cells[cell] += edge.toDouble()
                total += edge
                if (min(min(x,y),side-1-max(x,y)) < side/12) border += edge
            }
            val peak = cells.indices.maxBy { cells[it] }
            val x = (peak%8+.5)/8
            val y = (peak/8+.5)/8
            val distance = min(hypot(x-.5,y-.5),hypot(abs(x-.5)-1.0/6,abs(y-.5)-1.0/6))
            val strength = (total/(rgb.size*3)).coerceIn(0.0,1.0)
            val pull = ((border/max(1.0,total)-.32)*2).coerceIn(0.0,1.0)
            val concentration = cells.sortedDescending().take(12).sum()/max(1.0,total)
            return Composition(clipping, range, pull, strength*((concentration-.2)*2).coerceIn(0.0,1.0),
                strength*(1-distance*3).coerceIn(0.0,1.0), (warm/rgb.size/80).coerceIn(-1.0,1.0))
        }
    }
}
