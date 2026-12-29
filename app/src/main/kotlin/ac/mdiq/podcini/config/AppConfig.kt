package ac.mdiq.podcini.config

import ac.mdiq.podcini.sourcing.ssl.SslProviderInstaller
import ac.mdiq.podcini.utils.NetworkUtils.networkChangedDetected
import ac.mdiq.podcini.utils.NetworkUtils.networkMonitor
import ac.mdiq.podcini.playback.releaseAController
import ac.mdiq.podcini.shared.PodciniHttpClient.configProxy
import ac.mdiq.podcini.sourcing.AppGatewayRegistry
import ac.mdiq.podcini.storage.database.appPrefsFlow
import ac.mdiq.podcini.storage.database.cancelAppPrefs
import ac.mdiq.podcini.storage.database.cancelMonitorFeeds
import ac.mdiq.podcini.storage.database.cancelQueuesJob
import ac.mdiq.podcini.storage.database.getRealmInstance
import ac.mdiq.podcini.storage.database.initAppPrefs
import ac.mdiq.podcini.storage.database.initQueues
import ac.mdiq.podcini.storage.database.monitorFeeds
import ac.mdiq.podcini.storage.database.proxyConfig
import ac.mdiq.podcini.storage.model.cancelMonitorVolumes
import ac.mdiq.podcini.storage.model.monitorVolumes
import ac.mdiq.podcini.storage.utils.setupStorage
import ac.mdiq.podcini.utils.timeIt
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import ac.mdiq.podcini.R
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch


object AppConfig {

    val isInitialized =  MutableStateFlow(false)
    sealed interface InitializationState {
        data object Idle : InitializationState
        data object Loading : InitializationState
        data object Ready : InitializationState
        data class Failed(val cause: Throwable) : InitializationState
    }
    val initializationState = MutableStateFlow<InitializationState>(InitializationState.Idle)
    private val initializationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initLock = Any()
    private var initialization: Deferred<Unit>? = null
    var nmJob: Job? = null

    /** Cancellation of an activity must not cancel shared process initialization. */
    suspend fun awaitInitialized() {
        val task = synchronized(initLock) {
            initialization ?: initializationScope.async(start = CoroutineStart.LAZY) { initializeCore() }
                .also { initialization = it }
        }
        task.await()
    }

    fun prewarm() {
        initializationScope.launch {
            try { awaitInitialized() }
            catch (error: Exception) { android.util.Log.e("AppConfig", "Startup failed", error) }
        }
    }

    fun whenInitialized(activity: ComponentActivity, block: () -> Unit) {
        activity.lifecycleScope.launch {
            try {
                awaitInitialized()
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.e("AppConfig", "Initialization failed", error)
                android.app.AlertDialog.Builder(activity)
                    .setMessage(R.string.browse_load_failed)
                    .setPositiveButton(R.string.browse_retry) { _, _ ->
                        synchronized(initLock) {
                            if (initializationState.value is InitializationState.Failed) initialization = null
                        }
                        whenInitialized(activity, block)
                    }
                    .setNegativeButton(R.string.close) { _, _ -> activity.finish() }
                    .setOnCancelListener { activity.finish() }
                    .show()
            }
        }
    }

    private fun initializeCore() {
        initializationState.value = InitializationState.Loading
        try {
            ac.mdiq.podcini.utils.performanceTrace("database.open") { getRealmInstance() }
            ac.mdiq.podcini.utils.performanceTrace("startup.preferences") { initAppPrefs() }
            ac.mdiq.podcini.utils.performanceTrace("startup.tagMigration") { ac.mdiq.podcini.storage.tags.migrateTagPaths() }
            AppGatewayRegistry.initialize(appPrefsFlow!!.value.loadExternalApp, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

            if (nmJob == null) nmJob = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch { networkMonitor.networkFlow.collect { isConnected -> networkChangedDetected(isConnected) } }

            setupStorage()

            timeIt("ClientConfigurator Init started ")

            monitorFeeds()
            monitorVolumes()
            ac.mdiq.podcini.utils.performanceTrace("startup.sessions") { initQueues() }

            SslProviderInstaller.install()
            configProxy(proxyConfig)
            createNotificationChannels()
            ac.mdiq.podcini.sourcing.download.DownloadQueue.start()

            timeIt("ClientConfigurator Init ends ")

            isInitialized.value = true
            initializationState.value = InitializationState.Ready
            initializationScope.launch {
                try {
                    ac.mdiq.podcini.storage.tags.MediaTagRepository.schedule()
                    ac.mdiq.podcini.storage.library.MusicArtworkWorker.schedule()
                    ac.mdiq.podcini.storage.library.LibraryFolders.schedule()
                } catch (error: Exception) {
                    android.util.Log.e("AppConfig", "Deferred maintenance scheduling failed", error)
                }
            }
        } catch (error: Throwable) {
            initializationState.value = InitializationState.Failed(error)
            throw error
        }
    }

    fun destroy() {
        ac.mdiq.podcini.storage.database.closeLibraryCatalogue()
        nmJob?.cancel()
        nmJob = null
        releaseAController()
        cancelQueuesJob()
        cancelMonitorFeeds()
        cancelMonitorVolumes()
        cancelAppPrefs()
    }
}
