package kr.donian.otpvault.core

// 여러 기기(PC 확장프로그램·안드로이드 앱)의 보관소를 하나로 합치는 규칙 — PC 쪽 core/sync.js 와 같은 규칙이다.
// 규칙: ① 같은 id는 updatedAt 이 큰 쪽(같으면 내용 비교) ② HOTP 카운터는 counterAt 이 큰 쪽 ③ 삭제 기록(at)이 updatedAt 이상이면 삭제
//       ④ 서비스·계정 이름·비밀키가 같은 중복은 먼저 만든 쪽만 ⑤ 1년 지난 삭제 기록은 정리

class Tomb(val id: String, val at: Long) { fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("id" to id, "at" to at) }

class VaultData(var accounts: MutableList<Rec>, var deleted: MutableList<Tomb>) {
    fun toPayload(): LinkedHashMap<String, Any?> = linkedMapOf("accounts" to accounts, "deleted" to deleted.map { it.toMap() })
}

class MergeResult(val data: VaultData, val changedLocal: Boolean, val changedRemote: Boolean)

object Sync {
    const val TOMBSTONE_TTL_MS = 365L * 24 * 3600 * 1000

    // 보관소에서 꺼낸 내용을 현재 형식으로 맞춘다. (이전 버전 보관소에는 updatedAt·deleted 가 없다)
    @Suppress("UNCHECKED_CAST")
    fun adopt(payload: Map<String, Any?>?): VaultData {
        val accounts = ArrayList<Rec>()
        for (x in (payload?.get("accounts") as? List<*>) ?: emptyList<Any?>()) {
            val a = x as? Map<String, Any?> ?: continue
            val r: Rec = LinkedHashMap(a)
            if (r["updatedAt"] !is Number) r["updatedAt"] = if (r["createdAt"] is Number) r.long("createdAt") else 0L
            if (r["type"] == "hotp" && r["counterAt"] !is Number) r["counterAt"] = r.long("updatedAt")
            accounts.add(r)
        }
        val deleted = ArrayList<Tomb>()
        for (x in (payload?.get("deleted") as? List<*>) ?: emptyList<Any?>()) {
            val d = x as? Map<*, *> ?: continue
            val id = d["id"] as? String ?: continue; val at = d["at"] as? Number ?: continue
            deleted.add(Tomb(id, at.toLong()))
        }
        return VaultData(accounts, deleted)
    }

    // 고쳤을 때 시각을 찍는다. 기기 시계가 되돌아가 있어도 이전 값보다는 항상 커지게 한다.
    fun stamp(a: Rec, now: Long = System.currentTimeMillis()) { a["updatedAt"] = maxOf(now, a.long("updatedAt") + 1) }
    fun stampCounter(a: Rec, now: Long = System.currentTimeMillis()) { a["counterAt"] = maxOf(now, a.long("counterAt") + 1) }

    fun markDeleted(list: List<Tomb>, a: Map<String, Any?>, now: Long = System.currentTimeMillis()): MutableList<Tomb> {
        val rest = list.filter { it.id != a.str("id") }.toMutableList()
        rest.add(Tomb(a.str("id"), maxOf(now, a.long("updatedAt") + 1)))
        return rest
    }
    fun pruneDeleted(list: List<Tomb>, now: Long = System.currentTimeMillis()): MutableList<Tomb> = list.filter { it.at >= now - TOMBSTONE_TTL_MS }.toMutableList()

    private fun stable(v: Any?): String = Json.stringify(v, sortKeys = true)

    fun canonical(v: VaultData): String {
        val accounts = v.accounts.sortedWith { x, y -> if (x.str("id") < y.str("id")) -1 else 1 }
        val deleted = v.deleted.sortedWith { x, y -> if (x.id < y.id) -1 else 1 }.map { it.toMap() }
        return stable(linkedMapOf("accounts" to accounts, "deleted" to deleted))
    }

    private fun pickRecord(l: Rec?, r: Rec?): Rec {
        if (l == null) return LinkedHashMap(r!!)
        if (r == null) return LinkedHashMap(l)
        val base = if (l.long("updatedAt") != r.long("updatedAt")) { if (l.long("updatedAt") > r.long("updatedAt")) l else r }
                   else { if (stable(l) >= stable(r)) l else r }
        val out: Rec = LinkedHashMap(base)
        if (l["type"] == "hotp" && r["type"] == "hotp") {
            val cw = if (l.long("counterAt") != r.long("counterAt")) { if (l.long("counterAt") > r.long("counterAt")) l else r }
                     else { if (l.long("counter") >= r.long("counter")) l else r }
            out["counter"] = cw["counter"]; out["counterAt"] = cw["counterAt"]
        }
        return out
    }

    fun merge(local: VaultData, remote: VaultData, now: Long = System.currentTimeMillis()): MergeResult {
        val lm = LinkedHashMap<String, Rec>(); for (a in local.accounts) lm[a.str("id")] = a
        val rm = LinkedHashMap<String, Rec>(); for (a in remote.accounts) rm[a.str("id")] = a
        val tomb = LinkedHashMap<String, Tomb>()
        for (d in local.deleted + remote.deleted) { val t = tomb[d.id]; if (t == null || d.at > t.at) tomb[d.id] = Tomb(d.id, d.at) }

        val ids = local.accounts.map { it.str("id") } + remote.accounts.filter { !lm.containsKey(it.str("id")) }.map { it.str("id") } // 이 기기의 순서를 먼저 따른다
        var accounts = ArrayList<Rec>()
        for (id in ids) {
            val w = pickRecord(lm[id], rm[id])
            val t = tomb[id]
            if (t != null) { if (t.at >= w.long("updatedAt")) continue; tomb.remove(id) } // 삭제가 더 늦으면 삭제, 삭제 뒤에 고쳤다면 살림
            accounts.add(w)
        }

        // 같은 계정을 두 기기에서 따로 등록한 경우: 먼저 만든 쪽만 남기고 나머지는 삭제 기록으로 정리
        val groups = LinkedHashMap<String, MutableList<Rec>>()
        for (a in accounts) groups.getOrPut(Accounts.key(a) + "\u0000" + a.str("secret")) { ArrayList() }.add(a)
        val drop = HashSet<String>()
        for (g in groups.values) {
            if (g.size < 2) continue
            g.sortWith { x, y -> val c = x.long("createdAt").compareTo(y.long("createdAt")); if (c != 0) c else if (x.str("id") < y.str("id")) -1 else 1 }
            for (extra in g.drop(1)) { drop.add(extra.str("id")); tomb[extra.str("id")] = Tomb(extra.str("id"), maxOf(now, extra.long("updatedAt") + 1)) }
        }
        if (drop.isNotEmpty()) accounts = ArrayList(accounts.filter { it.str("id") !in drop })

        val deleted = pruneDeleted(tomb.values.toList(), now).sortedWith { x, y -> if (x.id < y.id) -1 else 1 }.toMutableList()
        val merged = VaultData(accounts, deleted)
        val c = canonical(merged)
        return MergeResult(merged, c != canonical(local), c != canonical(remote))
    }
}
