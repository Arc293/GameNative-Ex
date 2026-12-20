package app.gamenative.ex.tools

import app.gamenative.service.SteamService
import app.gamenative.ex.ExIntegration
import `in`.dragonbra.javasteam.enums.ELicenseFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Provider metadata never grants Steam Cloud access; only actual Steam package licenses do. */
object ProviderCloudPolicy {
    suspend fun localSavesOnly(appId: Int): Boolean = withContext(Dispatchers.IO) {
        if (ExIntegration.bundle(appId) == null && !ExIntegration.hasProviderInstallation(appId)) return@withContext false
        val service = SteamService.instance ?: return@withContext true
        val packages = service.licenseDao.getAllLicenses()
        val selectedPackage = SteamService.getPkgInfoOf(appId)
        packages.none { license ->
            ELicenseFlags.Expired !in license.licenseFlags &&
                (appId in license.appIds || (selectedPackage != null && license.packageId == selectedPackage.packageId))
        }
    }
}
