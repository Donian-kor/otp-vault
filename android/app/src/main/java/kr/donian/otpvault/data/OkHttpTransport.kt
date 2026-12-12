package kr.donian.otpvault.data

import kr.donian.otpvault.core.HttpResponse
import kr.donian.otpvault.core.HttpTransport
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

// 구글 드라이브와 주고받는 인터넷 통신. (이 앱이 인터넷을 쓰는 유일한 곳이며, 클라우드 연결을 켠 경우에만 쓴다)
class OkHttpTransport : HttpTransport {
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()

    override fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        val b = Request.Builder().url(url)
        var contentType: String? = null
        for ((k, v) in headers) { if (k.equals("Content-Type", ignoreCase = true)) contentType = v else b.header(k, v) }
        val needsBody = method != "GET" && method != "HEAD"
        val rb = if (needsBody) (body ?: ByteArray(0)).toRequestBody(contentType?.toMediaTypeOrNull()) else null
        b.method(method, rb)
        client.newCall(b.build()).execute().use { r -> return HttpResponse(r.code, r.body?.bytes() ?: ByteArray(0)) }
    }
}
