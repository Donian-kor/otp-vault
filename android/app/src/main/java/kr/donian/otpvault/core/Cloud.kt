package kr.donian.otpvault.core

import java.io.IOException
import java.net.URLEncoder

// 클라우드 동기화 엔진 — PC 쪽 core/cloud.js·core/gdrive.js 와 같은 방식.
// 클라우드에는 이 기기 보관소와 똑같이 암호화된 파일만 올라간다. 마스터 비밀번호와 복호화 키는 올라가지 않는다.

class CloudError(val code: String, message: String? = null) : Exception(message ?: code)

class Remote(val env: Envelope, val id: String? = null, val version: String? = null, val modifiedTime: String? = null, val size: String? = null)

interface CloudProvider {
    fun read(): Remote?                           // 클라우드에 있는 암호화된 보관소 (없으면 null)
    fun write(env: Envelope, base: Remote?)       // 올리기. 읽은 뒤 다른 기기가 올렸다면 CloudError("CONFLICT")
}

// 열려 있는 보관소: 암호 키 + 키 유도 설정 + 계정 목록 + 삭제 기록
class Session(var key: ByteArray, var kdf: KdfParams, var data: VaultData) {
    fun seal(format: String = Crypto.FORMAT, withDeleted: Boolean = true): Envelope =
        Crypto.seal(key, format, Crypto.FORMAT_VERSION, kdf, if (withDeleted) data.toPayload() else linkedMapOf("accounts" to data.accounts))
}

// status: uploaded / downloaded / merged / same / other-vault
class SyncResult(val status: String, val merged: MergeResult? = null, val remote: Remote? = null)

class Adopted(val session: Session, val env: Envelope, val changedRemote: Boolean)

object CloudSync {
    fun syncOnce(session: Session, provider: CloudProvider, retries: Int = 3): SyncResult {
        repeat(retries) {
            val remote = provider.read()
            if (remote == null) { provider.write(session.seal(), null); return SyncResult("uploaded") }
            if (remote.env.kdf.salt != session.kdf.salt) return SyncResult("other-vault", remote = remote)
            val payload = try { Crypto.openWithKey(remote.env, session.key) } catch (e: VaultException) { return SyncResult("other-vault", remote = remote) }
            val merged = Sync.merge(session.data, Sync.adopt(payload))
            if (merged.changedRemote) {
                try { provider.write(Crypto.seal(session.key, Crypto.FORMAT, Crypto.FORMAT_VERSION, session.kdf, merged.data.toPayload()), remote) }
                catch (e: CloudError) { if (e.code == "CONFLICT") return@repeat else throw e } // 그 사이 다른 기기가 올렸다면 처음부터 다시
            }
            val status = if (merged.changedRemote) (if (merged.changedLocal) "merged" else "uploaded") else (if (merged.changedLocal) "downloaded" else "same")
            return SyncResult(status, merged)
        }
        throw CloudError("CONFLICT")
    }

    // 합친 결과를 열려 있는 보관소에 반영한다.
    fun applyMerged(session: Session, merged: MergeResult) { session.data = merged.data }

    // 클라우드의 보관소를 이 기기의 보관소로 삼는다. (새 기기에서 처음 연결하거나, 다른 기기에서 비밀번호를 바꾼 경우)
    // local 이 있으면 이 기기의 계정을 클라우드 보관소에 합친다. changedRemote 가 true 이면 결과 env 를 클라우드에도 올려야 한다.
    fun adoptCloudVault(remote: Remote, password: String, local: VaultData?): Adopted {
        val (payload, key) = Crypto.openWithPassword(remote.env, password)
        val merged = Sync.merge(local ?: VaultData(ArrayList(), ArrayList()), Sync.adopt(payload))
        val s = Session(key, remote.env.kdf, merged.data)
        return Adopted(s, s.seal(), merged.changedRemote)
    }

    // 마스터 비밀번호를 바꾼 뒤: 클라우드의 보관소를 이 기기의 새 보관소로 바꿔 올린다. (호출 전에 syncOnce 로 먼저 합쳐 둘 것)
    fun replaceRemote(session: Session, provider: CloudProvider) { provider.write(session.seal(), provider.read()) }
}

// ---------- 구글 드라이브 (앱 전용 숨김 폴더 appDataFolder, 권한 drive.appdata) ----------
class HttpResponse(val status: Int, val body: ByteArray) { fun text(): String = String(body, Charsets.UTF_8) }
interface HttpTransport { @Throws(IOException::class) fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse }

class DriveProvider(
    private val http: HttpTransport,
    private val token: () -> String,                // 접근 토큰 (로그인이 필요하면 CloudError("AUTH"))
    private val onUnauthorized: () -> Unit = {},    // 401 이면 저장해 둔 토큰을 버리게 한다
) : CloudProvider {
    companion object {
        const val FILE_NAME = "otp-vault-sync.json"
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    }

    private fun call(method: String, url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null): HttpResponse {
        val h = HashMap(headers); h["Authorization"] = "Bearer " + token()
        val res = try { http.request(method, url, h, body) } catch (e: IOException) { throw CloudError("NETWORK", e.message) }
        if (res.status == 401) { onUnauthorized(); throw CloudError("AUTH", "HTTP 401") }
        if (res.status !in 200..299) throw CloudError(if (res.status == 403) "FORBIDDEN" else "HTTP", "HTTP ${res.status} ${res.text().take(200)}")
        return res
    }

    @Suppress("UNCHECKED_CAST")
    override fun read(): Remote? {
        val q = URLEncoder.encode("name = '$FILE_NAME'", "UTF-8").replace("+", "%20")
        val list = Json.parse(call("GET", "$API/files?spaces=appDataFolder&q=$q&orderBy=createdTime&pageSize=10&fields=files(id,version,modifiedTime,size)").text()) as Map<String, Any?>
        val f = (list["files"] as? List<Map<String, Any?>>)?.firstOrNull() ?: return null // 두 기기가 동시에 처음 만들어 둘이 생겼다면 가장 먼저 만든 것을 쓴다
        val id = f["id"] as String
        val env = try { Crypto.parseEnvelopeText(call("GET", "$API/files/$id?alt=media").text()) } catch (e: VaultException) { throw CloudError("BAD_DATA") }
        return Remote(env, id, f["version"]?.toString(), f["modifiedTime"] as? String, f["size"]?.toString())
    }

    @Suppress("UNCHECKED_CAST")
    override fun write(env: Envelope, base: Remote?) {
        val body = env.toJson()
        if (base?.id != null) {
            val cur = Json.parse(call("GET", "$API/files/${base.id}?fields=version").text()) as Map<String, Any?>
            if (cur["version"]?.toString() != base.version) throw CloudError("CONFLICT") // 읽은 뒤에 다른 기기가 올렸다
            call("PATCH", "$UPLOAD/files/${base.id}?uploadType=media&fields=id,version", mapOf("Content-Type" to "application/json"), body.toByteArray(Charsets.UTF_8))
            return
        }
        val boundary = "otpvault" + java.lang.Long.toString(System.nanoTime(), 36)
        val meta = Json.stringify(linkedMapOf("name" to FILE_NAME, "parents" to listOf("appDataFolder"), "mimeType" to "application/json"))
        val multipart = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n$body\r\n--$boundary--"
        call("POST", "$UPLOAD/files?uploadType=multipart&fields=id,version", mapOf("Content-Type" to "multipart/related; boundary=$boundary"), multipart.toByteArray(Charsets.UTF_8))
    }
}
