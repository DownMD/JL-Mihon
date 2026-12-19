package mihon.domain.companion.service

import kotlin.math.roundToInt

/**
 * Pure-Kotlin 64-bit difference hash (`dHash`) utility for automatic
 * JP ↔ EN companion page alignment.
 */
object PerceptualHasher {

    const val HASH_WIDTH = 9
    const val HASH_HEIGHT = 8
    const val MAX_ACCEPTABLE_DISTANCE = 24.0
    const val MIN_AMBIGUITY_MARGIN = 4.0
    const val MIN_VALID_PAIRS = 3
    private const val LOW_VARIANCE_THRESHOLD = 16.0

    data class AlignmentResult(
        val offset: Int,
        val meanDistance: Double,
        val pairCount: Int,
    )

    /**
     * Computes a 64-bit `dHash` over a `9 x 8` luminance grid resampled from ARGB [pixels].
     * Returns `null` if dimensions are invalid or if the image is too flat/blank to hash reliably.
     */
    fun dHash64(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Long? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return null
        }

        val luma = DoubleArray(HASH_WIDTH * HASH_HEIGHT)
        var sum = 0.0
        for (y in 0 until HASH_HEIGHT) {
            val srcY = if (height ==
                HASH_HEIGHT
            ) {
                y
            } else {
                ((y + 0.5) * height / HASH_HEIGHT).toInt().coerceIn(0, height - 1)
            }
            val rowOffset = srcY * width
            for (x in 0 until HASH_WIDTH) {
                val srcX = if (width ==
                    HASH_WIDTH
                ) {
                    x
                } else {
                    ((x + 0.5) * width / HASH_WIDTH).toInt().coerceIn(0, width - 1)
                }
                val argb = pixels[rowOffset + srcX]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val value = 0.299 * r + 0.587 * g + 0.114 * b
                luma[y * HASH_WIDTH + x] = value
                sum += value
            }
        }

        val mean = sum / luma.size
        var varianceSum = 0.0
        for (value in luma) {
            val diff = value - mean
            varianceSum += diff * diff
        }
        val variance = varianceSum / luma.size
        if (variance < LOW_VARIANCE_THRESHOLD) {
            return null
        }

        var hash = 0L
        var bit = 0
        for (y in 0 until HASH_HEIGHT) {
            val rowStart = y * HASH_WIDTH
            for (x in 0 until HASH_HEIGHT) {
                if (luma[rowStart + x] > luma[rowStart + x + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    /**
     * Checks whether a downsampled ARGB buffer has low luminance variance (e.g., blank page).
     */
    fun isLowVariance(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        return dHash64(pixels, width, height) == null
    }

    /**
     * Computes Hamming distance (`0..64`) between two 64-bit hashes.
     */
    fun hammingDistance(a: Long, b: Long): Int = (a xor b).countOneBits()

    /**
     * Finds the integer offset `k` in [offsetRange] such that `enIndex = jpIndex + k`
     * minimizes mean Hamming distance across valid non-null hash pairs.
     *
     * Requires at least [MIN_VALID_PAIRS] valid pairs, mean distance `<=` [maxDistance],
     * and separation `>=` [minMargin] over the second-best valid offset (when one exists).
     */
    fun findBestPageOffset(
        jpHashes: List<Long?>,
        enHashes: List<Long?>,
        offsetRange: IntRange = -3..5,
        minPairs: Int = MIN_VALID_PAIRS,
        maxDistance: Double = MAX_ACCEPTABLE_DISTANCE,
        minMargin: Double = MIN_AMBIGUITY_MARGIN,
    ): AlignmentResult? {
        if (jpHashes.isEmpty() || enHashes.isEmpty()) return null

        val candidates = mutableListOf<AlignmentResult>()
        for (offset in offsetRange) {
            var distanceSum = 0
            var pairCount = 0
            for (jpIndex in jpHashes.indices) {
                val enIndex = jpIndex + offset
                if (enIndex !in enHashes.indices) continue
                val jpHash = jpHashes[jpIndex] ?: continue
                val enHash = enHashes[enIndex] ?: continue
                distanceSum += hammingDistance(jpHash, enHash)
                pairCount++
            }
            if (pairCount >= minPairs) {
                val mean = distanceSum.toDouble() / pairCount
                candidates += AlignmentResult(
                    offset = offset,
                    meanDistance = (mean * 1000.0).roundToInt() / 1000.0,
                    pairCount = pairCount,
                )
            }
        }

        if (candidates.isEmpty()) return null

        val sorted = candidates.sortedBy { it.meanDistance }
        val best = sorted.first()
        if (best.meanDistance > maxDistance) {
            return null
        }

        if (sorted.size >= 2) {
            val secondBest = sorted[1]
            if (secondBest.meanDistance - best.meanDistance < minMargin) {
                return null
            }
        }

        return best
    }
}
