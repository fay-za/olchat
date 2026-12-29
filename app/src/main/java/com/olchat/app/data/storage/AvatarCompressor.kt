package com.olchat.app.data.storage

/**
 * Pure planning for avatar uploads: try a larger picture first and step down dimensions only when no JPEG quality
 * in the accepted range fits the byte budget. The actual bitmap encoding lives in [FileStore].
 */
object AvatarCompressor {
    /** Candidate maximum dimensions (px), largest first. */
    val DIMENSIONS = listOf(320, 256, 192, 128, 96)
    /** Candidate JPEG qualities for each dimension, best first. */
    val QUALITIES = listOf(90, 85, 80, 75, 70, 65, 60, 55, 50, 45, 40, 35, 30, 25, 20, 15)

    /**
     * Given the encoded size of a candidate, returns the index of the next candidate to try, or null when the
     * current candidate fits [targetBytes] (or when all candidates were tried).
     * Candidates are ordered as (dimension index, quality index); the first fit is the best quality/resolution.
     */
    fun nextCandidate(dimIndex: Int, qualityIndex: Int, encodedBytes: Int, targetBytes: Int = 16 * 1024): Pair<Int, Int>? {
        if (encodedBytes in 1..targetBytes) return null
        if (qualityIndex + 1 < QUALITIES.size) return dimIndex to qualityIndex + 1
        if (dimIndex + 1 < DIMENSIONS.size) return dimIndex + 1 to 0
        return null
    }

    /** True when the candidate is the last one available. */
    fun isLast(dimIndex: Int, qualityIndex: Int): Boolean = dimIndex == DIMENSIONS.lastIndex && qualityIndex == QUALITIES.lastIndex
}
