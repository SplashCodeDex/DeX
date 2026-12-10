package com.dexstudios.dex

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade
import com.dexstudios.dex.core.network.di.hydrateWave2Stores
import com.dexstudios.dex.di.appModule
import com.dexstudios.dex.di.attachAndroidServiceTransports
import com.dexstudios.dex.network.DeviceManager
import com.dexstudios.dex.network.PermissionManager
import com.dexstudios.dex.network.TransferHistory
import com.dexstudios.dex.network.UploadWorkRequestFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import timber.log.Timber

class DeXApplication : Application(), SingletonImageLoader.Factory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        DeviceManager.init(this)
        TransferHistory.init(this)
        // Restore persisted "permanently denied" permission flags (survives process restarts)
        PermissionManager.init(this)

        // Surface persisted Direct Share targets immediately at process start, before
        // discovery completes, so the share sheet offers paired PCs even while offline.
        ShortcutHelper.syncShareShortcuts(this, emptyList())

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        val koinApp = startKoin {
            androidLogger()
            androidContext(this@DeXApplication)
            modules(appModule)
        }

        attachAndroidServiceTransports(this, koinApp.koin)

        appScope.launch {
            runCatching { hydrateWave2Stores(koinApp.koin) }
                .onFailure { Timber.w(it, "Wave 2 store hydration deferred") }
            runCatching { UploadWorkRequestFactory.pruneFinished(this@DeXApplication) }
                .onFailure { Timber.w(it, "Manifest cleanup deferred") }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(coil3.video.VideoFrameDecoder.Factory())
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, 0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("image_cache"))
                .maxSizeBytes(50L * 1024 * 1024) // 50MB
                .build()
        }
        .crossfade(true)
        .build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            SingletonImageLoader.get(this).memoryCache?.clear()
        }
    }
}
