package dev.jamtrack.provider

import dev.jamtrack.model.MusicTrack
import dev.jamtrack.model.ResolvedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import java.util.concurrent.ConcurrentHashMap

class ProviderRegistry {
    private val providers = ConcurrentHashMap<String, MusicProvider>()

    fun register(provider: MusicProvider) {
        require(provider.id.matches(Regex("[a-z0-9][a-z0-9._-]{1,63}"))) {
            "Provider IDs must be 2-64 lowercase letters, digits, dots, underscores, or hyphens."
        }
        check(providers.putIfAbsent(provider.id, provider) == null) {
            "A provider with ID '${provider.id}' is already registered."
        }
    }

    fun unregister(providerId: String): Boolean = providers.remove(providerId) != null
    fun providerIds(): Set<String> = providers.keys.toSortedSet()

    suspend fun search(query: String, limitPerProvider: Int = 20): MusicSearchResponse {
        val normalizedQuery = query.trim()
        require(normalizedQuery.isNotEmpty()) { "Search query cannot be empty." }
        require(limitPerProvider in 1..100) { "Search limit must be between 1 and 100." }

        val snapshot = providers.values.sortedBy { it.id }
        val outcomes: List<SearchOutcome> = supervisorScope {
            snapshot.map { provider ->
                async {
                    try {
                        val tracks = provider.search(normalizedQuery, limitPerProvider)
                            .filter { it.providerId == provider.id }
                        SearchOutcome.Success(tracks)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        SearchOutcome.Failed(
                            ProviderFailure(provider.id, error.message ?: error::class.simpleName.orEmpty()),
                        )
                    }
                }
            }.map { it.await() }
        }

        return MusicSearchResponse(
            tracks = outcomes.filterIsInstance<SearchOutcome.Success>().flatMap { it.tracks },
            failures = outcomes.filterIsInstance<SearchOutcome.Failed>().map { it.failure },
        )
    }

    suspend fun resolve(track: MusicTrack): ResolvedAudio =
        (providers[track.providerId]
            ?: throw IllegalArgumentException("Provider '${track.providerId}' is not registered."))
            .resolve(track).also {
                require(it.track.id == track.id && it.track.providerId == track.providerId) {
                    "Provider '${track.providerId}' resolved a different track."
                }
            }

    private sealed interface SearchOutcome {
        data class Success(val tracks: List<MusicTrack>) : SearchOutcome
        data class Failed(val failure: ProviderFailure) : SearchOutcome
    }
}
