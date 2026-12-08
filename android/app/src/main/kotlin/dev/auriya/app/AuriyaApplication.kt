package dev.auriya.app

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade
import com.topjohnwu.superuser.Shell
import dev.auriya.app.util.HttpUrlConnectionFetcher
import dev.auriya.app.util.LocaleHelper

class AuriyaApplication :
    Application(),
    SingletonImageLoader.Factory {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(base))
    }

    override fun onCreate() {
        // Configure the global libsu Shell BEFORE super.onCreate so any
        // early IO that touches /data/adb/* uses the cached root shell.
        // FLAG_MOUNT_MASTER ensures we see the real filesystem (not the
        // module's overlay) when reading config/log paths.
        Shell.enableVerboseLogging = false
        Shell.setDefaultBuilder(
            Shell.Builder
                .create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(10),
        )
        super.onCreate()
        LocaleHelper.applySavedLocale(this)
        dev.auriya.app.data.stats.BenchmarkRecorder
            .getInstance(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader
            .Builder(context)
            .crossfade(true)
            .memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }.diskCache {
                DiskCache
                    .Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(32L * 1024 * 1024)
                    .build()
            }.components { add(HttpUrlConnectionFetcher.Factory()) }
            .build()
}
