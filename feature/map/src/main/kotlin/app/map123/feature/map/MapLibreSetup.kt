package app.map123.feature.map

import android.content.Context
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

object MapLibreSetup {
    /** One HTTP client with the 123Map User-Agent, shared by the map and the area downloader. */
    lateinit var httpClient: OkHttpClient
        private set

    fun init(context: Context, versionName: String) {
        MapLibre.getInstance(context)
        httpClient = OkHttpClient.Builder()
            .addInterceptor(UserAgentInterceptor("123Map/$versionName (Android)"))
            .build()
        HttpRequestUtil.setOkHttpClient(httpClient)
    }
}
