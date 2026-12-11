package com.tvatlas.player.vod

import com.tvatlas.core.vod.CatalogEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class PreparedVodRoute<R>(val episode: CatalogEpisode, val source: String, val route: R)

/** A failed source excludes only its own candidates. Never replace its route with another source's. */
internal suspend fun <R : Any> prepareVodRoutes(
    candidates: List<CatalogEpisode>,
    episodeSources: Map<String, String>,
    prepare: suspend (String) -> R,
    onUnavailable: (Exception) -> Unit = {},
): List<PreparedVodRoute<R>> {
    val bySource = mutableMapOf<String, R?>()
    val ready = mutableListOf<PreparedVodRoute<R>>()
    for (episode in candidates.distinctBy { it.url }) {
        currentCoroutineContext().ensureActive()
        val source = episodeSources[episode.url] ?: continue
        if (!bySource.containsKey(source)) {
            bySource[source] = try {
                prepare(source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onUnavailable(error)
                null
            }
        }
        bySource[source]?.let { ready += PreparedVodRoute(episode, source, it) }
    }
    currentCoroutineContext().ensureActive()
    return ready
}
