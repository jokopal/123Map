package app.map123.feature.map

import android.content.Context
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

object MapLibreSetup {
    fun init(context: Context, versionName: String) {
        MapLibre.getInstance(context)
        HttpRequestUtil.setOkHttpClient(
            OkHttpClient.Builder()
                .addInterceptor(UserAgentInterceptor("123Map/$versionName (Android)"))
                .build(),
        )
    }
}
