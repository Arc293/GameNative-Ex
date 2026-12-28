package app.gamenative.ex

import app.gamenative.ex.hubcap.HubcapRepository
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.Context
import app.gamenative.data.SteamApp
import app.gamenative.db.dao.SteamAppDao
import timber.log.Timber

internal class ExLibrary(private val context: Context, private val steamAppDao: SteamAppDao) {
    @Volatile var hubcapRegisteredAppIds: Set<Int> = emptySet()
        private set
    @Volatile var hubcapSourceAppIds: Set<Int> = emptySet()
        private set

    @Volatile var installedAppIds: Set<Int> = emptySet()
        private set

    fun refresh(appId: Int, base: SteamApp): SteamApp =
        if (appId in hubcapSourceAppIds) {
            try { ExIntegration.decorate(appId, base) ?: base }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) {
                Timber.w(failure, "Could not refresh provider metadata for app %d", appId)
                base
            }
        } else base

    fun apps(includeExpired: Boolean) =
        combine(
            steamAppDao.getAllOwnedApps(includeExpired = includeExpired),
            steamAppDao.observeInstalledGames().distinctUntilChanged(),
            HubcapRepository.get(context).registrations,
            ExIntegration.sourceChanges,
        ) { owned, installed, registered, _ ->
            installedAppIds = installed.map { it.id }.toSet()
            hubcapRegisteredAppIds = registered.map { it.appId }.toSet()
            hubcapSourceAppIds = registered.filter { ExIntegration.usesHubcap(context, it.appId) }
                .map { it.appId }.toSet()
            val additional = registered.map { registration ->
                val base = steamAppDao.findApp(registration.appId)
                val fallback = base ?: SteamApp(
                    id = registration.appId,
                    name = registration.name,
                    type = app.gamenative.enums.AppType.game,
                )
                if (registration.appId !in hubcapSourceAppIds) {
                    fallback
                } else {
                    try {
                        val bundle = HubcapRepository.get(context).getBundle(registration.appId)
                        if (bundle == null) fallback else ExIntegration.asSteamApp(bundle, base)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Timber.w(failure, "Hubcap metadata unavailable for app %d; keeping the remaining library available", registration.appId)
                        fallback
                    }
                }
            }
            // Keep one identity for a title, regardless of which catalog supplied it.
            (owned + installed + additional).associateBy { it.id }.values.toList()
        }
}
