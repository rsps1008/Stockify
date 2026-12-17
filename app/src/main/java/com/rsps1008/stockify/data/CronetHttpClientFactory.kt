package com.rsps1008.stockify.data

import android.content.Context
import android.util.Log
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import com.google.net.cronet.okhttptransport.CronetInterceptor
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import okhttp3.Interceptor
import okhttp3.Response
import org.chromium.net.CronetEngine
import java.util.concurrent.TimeUnit

/**
 * Creates a Ktor [HttpClient] backed by OkHttp + Google Play Services Cronet
 * when an Android [Context] is available, falling back cleanly to OkHttp or CIO
 * in JVM unit tests or environments without Play Services Cronet.
 */
object CronetHttpClientFactory {
    private const val TAG = "CronetHttpClientFactory"
    private const val PROVIDER_INSTALL_TIMEOUT_SECONDS = 3L

    private val engineLock = Any()

    @Volatile
    private var cachedCronetEngine: CronetEngine? = null

    @Volatile
    private var cronetInitializationFailed = false

    fun createHttpClient(
        applicationContext: Context?,
        timeoutMillis: Long = 10_000L,
        configure: HttpClientConfig<*>.() -> Unit = {}
    ): HttpClient {
        if (applicationContext == null) {
            return HttpClient(CIO) {
                install(HttpTimeout) {
                    requestTimeoutMillis = timeoutMillis
                    connectTimeoutMillis = timeoutMillis
                    socketTimeoutMillis = timeoutMillis
                }
                configure()
            }
        }

        val appContext = applicationContext.applicationContext
        return HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                    readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                    writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                    callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                    addInterceptor(LazyCronetInterceptor(appContext))
                }
            }
            install(HttpTimeout) {
                requestTimeoutMillis = timeoutMillis
                connectTimeoutMillis = timeoutMillis
                socketTimeoutMillis = timeoutMillis
            }
            configure()
        }
    }

    internal fun isCronetActive(): Boolean = cachedCronetEngine != null

    internal fun getOrCreateCronetEngine(appContext: Context): CronetEngine? {
        cachedCronetEngine?.let { return it }
        if (cronetInitializationFailed) return null
        return synchronized(engineLock) {
            cachedCronetEngine?.let { return@synchronized it }
            if (cronetInitializationFailed) return@synchronized null
            try {
                Tasks.await(
                    CronetProviderInstaller.installProvider(appContext),
                    PROVIDER_INSTALL_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
                val engine = CronetEngine.Builder(appContext)
                    .enableHttp2(true)
                    .enableQuic(true)
                    .build()
                cachedCronetEngine = engine
                Log.i(TAG, "Initialized Google Play Services CronetEngine")
                engine
            } catch (e: Exception) {
                cronetInitializationFailed = true
                Log.w(TAG, "Play Services Cronet unavailable; falling back to OkHttp", e)
                null
            }
        }
    }

    private class LazyCronetInterceptor(
        private val appContext: Context
    ) : Interceptor {
        @Volatile
        private var delegate: Interceptor? = null

        override fun intercept(chain: Interceptor.Chain): Response {
            val activeDelegate = delegate ?: getOrCreateCronetEngine(appContext)?.let { engine ->
                CronetInterceptor.newBuilder(engine).build().also { delegate = it }
            }
            return if (activeDelegate != null) {
                activeDelegate.intercept(chain)
            } else {
                chain.proceed(chain.request())
            }
        }
    }
}
