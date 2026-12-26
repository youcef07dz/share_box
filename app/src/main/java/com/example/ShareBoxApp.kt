package com.example

import android.app.Application
import com.example.data.db.ShareBoxDatabase
import com.example.data.prefs.SettingsStore
import com.example.transfer.http.HttpFileServer
import com.example.transfer.protocol.TransferEngine
import com.example.transfer.transport.NearbyDiscovery
import com.example.transfer.transport.TransportManager

/**
 * Manual dependency container keeping APK footprint minimal (zero DI reflection/annotation overhead).
 */
class AppContainer(app: Application) {
    val database: ShareBoxDatabase = ShareBoxDatabase.getInstance(app)
    val settingsStore: SettingsStore = SettingsStore(app)
    val transportManager: TransportManager = TransportManager(app)
    val nearbyDiscovery: NearbyDiscovery = NearbyDiscovery(app)
    val transferEngine: TransferEngine = TransferEngine(app, database, transportManager)
    val httpFileServer: HttpFileServer = HttpFileServer(
        context = app,
        database = database,
        ipProvider = { transportManager.primaryHostIp() },
    )
}

class ShareBoxApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
