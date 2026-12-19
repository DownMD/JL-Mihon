package mihon.domain.companion.service

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PerceptualHasherTest {

    private fun makeArgb(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    private fun makePattern(seed: Int, brightnessDelta: Int = 0, invert: Boolean = false): IntArray {
        val w = PerceptualHasher.HASH_WIDTH
        val h = PerceptualHasher.HASH_HEIGHT
        return IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val raw = ((x * 37 + y * 53 + seed * 97) % 220) + 15
            val v = (if (invert) 255 - raw else raw + brightnessDelta).coerceIn(0, 255)
            makeArgb(v, v, v)
        }
    }

    @Test
    fun `identical images have zero hamming distance`() {
        val pixels = makePattern(seed = 1)
        val h1 = PerceptualHasher.dHash64(pixels, 9, 8).shouldNotBeNull()
        val h2 = PerceptualHasher.dHash64(pixels, 9, 8).shouldNotBeNull()

        PerceptualHasher.hammingDistance(h1, h2) shouldBe 0
    }

    @Test
    fun `brightness shifted image keeps very low distance`() {
        val base = makePattern(seed = 2)
        val brighter = makePattern(seed = 2, brightnessDelta = 15)
        val h1 = PerceptualHasher.dHash64(base, 9, 8).shouldNotBeNull()
        val h2 = PerceptualHasher.dHash64(brighter, 9, 8).shouldNotBeNull()

        (PerceptualHasher.hammingDistance(h1, h2) <= 4) shouldBe true
    }

    @Test
    fun `inverted image has maximum hamming distance`() {
        val base = makePattern(seed = 3)
        val inverted = makePattern(seed = 3, invert = true)
        val h1 = PerceptualHasher.dHash64(base, 9, 8).shouldNotBeNull()
        val h2 = PerceptualHasher.dHash64(inverted, 9, 8).shouldNotBeNull()

        (PerceptualHasher.hammingDistance(h1, h2) >= 56) shouldBe true
    }

    @Test
    fun `blank flat image returns null hash`() {
        val blank = IntArray(9 * 8) { makeArgb(250, 250, 250) }
        PerceptualHasher.dHash64(blank, 9, 8).shouldBeNull()
        PerceptualHasher.isLowVariance(blank, 9, 8) shouldBe true
    }

    @Test
    fun `recovers positive and negative offsets within range`() {
        val baseHashes = (0 until 8).map { i ->
            PerceptualHasher.dHash64(makePattern(seed = i * 11 + 1), 9, 8).shouldNotBeNull()
        }

        // EN has 2 extra leading credit pages => enIndex = jpIndex + 2
        val enPlus2 = listOf(0x0000_FFFF_0000_FFFFL, 0x1234_5678_9ABC_DEF0L) + baseHashes
        val resultPlus2 = PerceptualHasher.findBestPageOffset(baseHashes, enPlus2)
        resultPlus2.shouldNotBeNull()
        resultPlus2.offset shouldBe 2
        resultPlus2.meanDistance shouldBe 0.0

        // JP has 1 extra leading cover page => enIndex = jpIndex - 1
        val enMinus1 = baseHashes.drop(1)
        val resultMinus1 = PerceptualHasher.findBestPageOffset(baseHashes, enMinus1)
        resultMinus1.shouldNotBeNull()
        resultMinus1.offset shouldBe -1
        resultMinus1.meanDistance shouldBe 0.0
    }

    @Test
    fun `rejects match with fewer than minimum valid pairs`() {
        val hashes = listOf(0x1111L, 0x2222L)
        PerceptualHasher.findBestPageOffset(hashes, hashes).shouldBeNull()
    }

    @Test
    fun `rejects ambiguous identical hashes across offsets`() {
        val same = List(6) { 0x0F0F_0F0F_0F0F_0F0FL }
        PerceptualHasher.findBestPageOffset(same, same).shouldBeNull()
    }
}
