package app.map123.feature.map

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentInterceptorTest {
    @Test
    fun setsUserAgent() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse())
            val client = OkHttpClient.Builder().addInterceptor(UserAgentInterceptor("123Map/0.1.0 (Android)")).build()
            client.newCall(Request.Builder().url(server.url("/t.png")).build()).execute().close()
            assertEquals("123Map/0.1.0 (Android)", server.takeRequest().getHeader("User-Agent"))
        }
    }
}
