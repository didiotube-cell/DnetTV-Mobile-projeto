package br.com.streamhub

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Carregador de imagens: cache grande em memória e em disco para as capas aparecerem rápido. */
class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // fotos e fundos dos perfis começam a baixar já na abertura, em paralelo com a conferência de ativação
        Net.bg.execute { try { Img.warmProfiles(this) } catch (e: Exception) { } }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.30).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(300L * 1024 * 1024).build() }
            .okHttpClient {
                val d = okhttp3.Dispatcher()
                d.maxRequests = 96
                d.maxRequestsPerHost = 32
                OkHttpClient.Builder()
                    .dispatcher(d)
                    .connectionPool(okhttp3.ConnectionPool(32, 5, TimeUnit.MINUTES))
                    .retryOnConnectionFailure(true)
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(false)
            .allowRgb565(true)   // capas/fotos usam metade da memória (quem precisa de qualidade total já pede allowRgb565(false))
            .build()
    }
}
