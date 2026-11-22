package com.example.recorder

import kotlin.math.sqrt

/** Acoustic x-vector grouping within one recording. IDs are estimates, never identities or roles. */
class SpeakerClusterer(private val maximumDistance: Double = 0.55, private val minimumFrames: Int = 150) {
    private val centroids = mutableListOf<DoubleArray>()
    val speakerCount get() = centroids.size
    fun identify(vector: DoubleArray?, frames: Int, excluded: Set<String> = emptySet()): String {
        if (vector == null || frames < minimumFrames || vector.isEmpty() || (centroids.isNotEmpty() && vector.size != centroids.first().size) || vector.any { !it.isFinite() }) return "Speaker unknown"
        val norm = sqrt(vector.sumOf { it * it })
        if (norm < 1e-9) return "Speaker unknown"
        val unit = DoubleArray(vector.size) { vector[it] / norm }
        val distances = centroids.mapIndexed { index, centroid ->
            if (centroid.size != unit.size || "Speaker ${index + 1} (estimated)" in excluded) Double.POSITIVE_INFINITY else 1.0 - centroid.indices.sumOf { centroid[it] * unit[it] }
        }
        val closest = distances.indices.minByOrNull { distances[it] }
        val index = if (closest != null && distances[closest] <= maximumDistance) {
            val average = DoubleArray(unit.size) { centroids[closest][it] * .9 + unit[it] * .1 }
            val length = sqrt(average.sumOf { it * it })
            centroids[closest] = DoubleArray(unit.size) { average[it] / length }; closest
        } else { centroids.add(unit); centroids.lastIndex }
        return "Speaker ${index + 1} (estimated)"
    }
}
