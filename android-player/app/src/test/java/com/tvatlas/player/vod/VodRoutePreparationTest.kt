package com.tvatlas.player.vod

import com.tvatlas.core.vod.CatalogEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class VodRoutePreparationTest {
    private fun line(name: String) = CatalogEpisode("正片", "https://fixture.test/$name.mp4", name)

    @Test fun unavailableProxyDropsOnlyItsOwnLinesAndSurvivingNetworksStayExact() = runBlocking {
        val first = line("proxy-broken")
        val second = line("same-broken-proxy")
        val healthyA = line("healthy-proxy")
        val healthyB = line("explicit-direct")
        val unmapped = line("missing-mapping")
        val attempted = mutableListOf<String>()
        val errors = mutableListOf<Exception>()
        val routes = prepareVodRoutes(listOf(first, healthyA, second, healthyB, unmapped, healthyA),
            mapOf(first.url to "broken", second.url to "broken", healthyA.url to "healthy", healthyB.url to "direct"),
            prepare = { source ->
                attempted += source
                when (source) {
                    "broken" -> throw IOException("proxy unavailable")
                    "healthy" -> "configured proxy"
                    "direct" -> "configured direct"
                    else -> error("unexpected source")
                }
            }, onUnavailable = { errors += it })
        assertEquals(listOf("broken", "healthy", "direct"), attempted)
        assertEquals(listOf(healthyA, healthyB), routes.map { it.episode })
        assertEquals(listOf("configured proxy", "configured direct"), routes.map { it.route })
        assertEquals(1, errors.size)
    }

    @Test fun allUnavailableDoesNotManufactureADirectRoute() = runBlocking {
        val media = line("broken")
        val prepared = prepareVodRoutes<String>(listOf(media), mapOf(media.url to "broken"),
            prepare = { throw IOException("proxy unavailable") })
        assertTrue(prepared.isEmpty())
    }

    @Test fun cancellationDoesNotTryAnotherSource() = runBlocking {
        val first = line("cancel-first")
        val second = line("never-attempt")
        val attempted = mutableListOf<String>()
        var classifiedAsUnavailable = false
        try {
            prepareVodRoutes<String>(listOf(first, second), mapOf(first.url to "first", second.url to "second"),
                prepare = { attempted += it; throw CancellationException("selection replaced") },
                onUnavailable = { classifiedAsUnavailable = true })
            fail("Cancellation should propagate")
        } catch (_: CancellationException) { }
        assertEquals(listOf("first"), attempted)
        assertFalse(classifiedAsUnavailable)
    }
}
