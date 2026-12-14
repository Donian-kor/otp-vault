package kr.donian.otpvault.core

import java.util.UUID

// 열려 있는 보관소(Session)에 대한 계정 추가·수정·삭제. PC 확장프로그램 app.js 의 같은 동작을 그대로 옮겼다.
class AddResult(val added: Int, val replaced: Int, val skipped: Int)
class ParsedAccounts(val accounts: List<Map<String, Any?>>, val skipped: Int)

object VaultOps {
    fun find(s: Session, id: String): Rec? = s.data.accounts.firstOrNull { it.str("id") == id }

    // 수기 입력은 일괄 가져오기와 달리 잘못된 키를 건너뛰지 않고 원인을 그대로 알린다.
    fun addManual(s: Session, raw: Map<String, Any?>, now: Long = System.currentTimeMillis()): Rec {
        val a = Accounts.normalize(raw)
        if (s.data.accounts.any { Accounts.key(it) == Accounts.key(a) }) {
            throw IllegalArgumentException("같은 서비스·계정 이름이 이미 있습니다.")
        }
        val rec: Rec = LinkedHashMap(a)
        rec["id"] = UUID.randomUUID().toString()
        rec["favorite"] = raw["favorite"] == true
        rec["createdAt"] = now
        rec["updatedAt"] = now
        if (a["type"] == "hotp") rec["counterAt"] = now
        s.data.accounts.add(rec)
        return rec
    }

    // 목록을 한꺼번에 추가한다. 같은 서비스·계정 이름이 있으면 replace=false 이면 건너뛰고, true 이면 덮어쓴다.
    fun addAll(s: Session, list: List<Map<String, Any?>>, replace: Boolean = false, now: Long = System.currentTimeMillis()): AddResult {
        val index = HashMap<String, Rec>(); for (a in s.data.accounts) index[Accounts.key(a)] = a
        var added = 0; var replaced = 0; var skipped = 0
        for (raw in list) {
            val a = try { Accounts.normalize(raw) } catch (e: IllegalArgumentException) { skipped++; continue }
            val k = Accounts.key(a); val ex = index[k]
            if (ex != null) {
                if (replace) {
                    val oc = ex["counter"]; ex.putAll(a); Sync.stamp(ex, now)
                    if (ex["type"] == "hotp" && (ex["counter"] != oc || ex["counterAt"] !is Number)) Sync.stampCounter(ex, now)
                    replaced++
                } else skipped++
                continue
            }
            val rec: Rec = LinkedHashMap(a)
            rec["id"] = UUID.randomUUID().toString(); rec["favorite"] = raw["favorite"] == true; rec["createdAt"] = now; rec["updatedAt"] = now
            if (a["type"] == "hotp") rec["counterAt"] = now
            s.data.accounts.add(rec); index[k] = rec; added++
        }
        return AddResult(added, replaced, skipped)
    }

    fun toggleFavorite(s: Session, id: String, now: Long = System.currentTimeMillis()) {
        val a = find(s, id) ?: return
        a["favorite"] = !a.bool("favorite"); Sync.stamp(a, now)
    }

    // HOTP: 서비스에서 인증에 성공한 뒤 "다음 번호"를 눌러 카운터를 올린다. (카운터는 updatedAt 을 올리지 않고 counterAt 만 올린다)
    fun nextCounter(s: Session, id: String, now: Long = System.currentTimeMillis()) {
        val a = find(s, id) ?: return
        a["counter"] = a.long("counter") + 1; Sync.stampCounter(a, now)
    }

    // 수정: 이름·알고리즘 등. 같은 이름이 다른 계정에 이미 있으면 오류.
    fun edit(s: Session, id: String, fields: Map<String, Any?>, now: Long = System.currentTimeMillis()) {
        val a = find(s, id) ?: throw IllegalArgumentException("계정을 찾을 수 없습니다.")
        val merged = LinkedHashMap<String, Any?>(a); merged.putAll(fields)
        val n = Accounts.normalize(merged)
        if (s.data.accounts.any { it !== a && Accounts.key(it) == Accounts.key(n) }) throw IllegalArgumentException("같은 서비스·계정 이름이 이미 있습니다.")
        val oc = a["counter"]; a.putAll(n); Sync.stamp(a, now)
        if (a["type"] == "hotp" && a["counter"] != oc) Sync.stampCounter(a, now)
    }

    fun delete(s: Session, id: String, now: Long = System.currentTimeMillis()) {
        val a = find(s, id) ?: return
        s.data.deleted = Sync.markDeleted(s.data.deleted, a, now)
        s.data.accounts.remove(a)
    }

    // 즐겨찾기를 위에, 그 안에서는 이름순
    fun sorted(s: Session): List<Rec> {
        val base = s.data.accounts.sortedBy { (it.str("issuer") + it.str("label")).lowercase() }
        return base.filter { it.bool("favorite") } + base.filter { !it.bool("favorite") }
    }
}
