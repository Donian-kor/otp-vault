package kr.donian.otpvault.core

// Argon2id (RFC 9106, 버전 0x13) 와 BLAKE2b — 외부 라이브러리 없는 순수 Kotlin 구현.
// PC 확장프로그램(core/argon2.js)과 같은 결과가 나와야 같은 보관소를 열 수 있다. (verify 폴더의 시험으로 확인)

object Blake2b {
    private val IV = longArrayOf(
        0x6a09e667f3bcc908UL.toLong(), 0xbb67ae8584caa73bUL.toLong(), 0x3c6ef372fe94f82bUL.toLong(), 0xa54ff53a5f1d36f1UL.toLong(),
        0x510e527fade682d1UL.toLong(), 0x9b05688c2b3e6c1fUL.toLong(), 0x1f83d9abfb41bd6bUL.toLong(), 0x5be0cd19137e2179UL.toLong(),
    )
    private val SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4), intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13), intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11), intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5), intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
    )

    private fun g(v: LongArray, a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
        v[a] = v[a] + v[b] + x; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
        v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
        v[a] = v[a] + v[b] + y; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
        v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
    }

    private fun compress(h: LongArray, block: ByteArray, t: Long, last: Boolean) {
        val m = LongArray(16)
        for (i in 0 until 16) {
            var w = 0L
            for (b in 7 downTo 0) w = (w shl 8) or (block[i * 8 + b].toLong() and 0xff)
            m[i] = w
        }
        val v = LongArray(16)
        for (i in 0 until 8) { v[i] = h[i]; v[i + 8] = IV[i] }
        v[12] = v[12] xor t
        if (last) v[14] = v[14].inv()
        for (r in 0 until 12) {
            val s = SIGMA[r % 10]
            g(v, 0, 4, 8, 12, m[s[0]], m[s[1]]); g(v, 1, 5, 9, 13, m[s[2]], m[s[3]])
            g(v, 2, 6, 10, 14, m[s[4]], m[s[5]]); g(v, 3, 7, 11, 15, m[s[6]], m[s[7]])
            g(v, 0, 5, 10, 15, m[s[8]], m[s[9]]); g(v, 1, 6, 11, 12, m[s[10]], m[s[11]])
            g(v, 2, 7, 8, 13, m[s[12]], m[s[13]]); g(v, 3, 4, 9, 14, m[s[14]], m[s[15]])
        }
        for (i in 0 until 8) h[i] = h[i] xor v[i] xor v[i + 8]
    }

    fun hash(input: ByteArray, outLen: Int = 64): ByteArray {
        require(outLen in 1..64)
        val h = IV.copyOf()
        h[0] = h[0] xor 0x01010000L xor outLen.toLong()
        val n = maxOf(1, (input.size + 127) / 128)
        val block = ByteArray(128)
        for (i in 0 until n) {
            java.util.Arrays.fill(block, 0)
            val from = i * 128
            val len = maxOf(0, minOf(128, input.size - from))
            System.arraycopy(input, from, block, 0, len)
            val last = i == n - 1
            compress(h, block, if (last) input.size.toLong() else ((i + 1) * 128).toLong(), last)
        }
        val out = ByteArray(64)
        for (i in 0 until 8) for (b in 0 until 8) out[i * 8 + b] = ((h[i] ushr (8 * b)) and 0xff).toByte()
        return out.copyOf(outLen)
    }
}

object Argon2 {
    private fun le32(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size }); var p = 0
        for (x in parts) { System.arraycopy(x, 0, out, p, x.size); p += x.size }
        return out
    }

    private fun hPrime(input: ByteArray, t: Int): ByteArray { // 가변 길이 해시 H'
        val pre = concat(le32(t), input)
        if (t <= 64) return Blake2b.hash(pre, t)
        val r = (t + 31) / 32 - 2
        val out = ByteArray(t)
        var v = Blake2b.hash(pre, 64)
        System.arraycopy(v, 0, out, 0, 32)
        for (i in 1 until r) { v = Blake2b.hash(v, 64); System.arraycopy(v, 0, out, i * 32, 32) }
        val tail = Blake2b.hash(v, t - 32 * r)
        System.arraycopy(tail, 0, out, r * 32, tail.size)
        return out
    }

    private fun fBlaMka(x: Long, y: Long): Long = x + y + 2L * (x and 0xFFFFFFFFL) * (y and 0xFFFFFFFFL)

    private fun gMix(v: LongArray, a: Int, b: Int, c: Int, d: Int) {
        v[a] = fBlaMka(v[a], v[b]); v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
        v[c] = fBlaMka(v[c], v[d]); v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
        v[a] = fBlaMka(v[a], v[b]); v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
        v[c] = fBlaMka(v[c], v[d]); v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
    }

    private fun round16(v: LongArray, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int,
                        i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int) {
        gMix(v, i0, i4, i8, i12); gMix(v, i1, i5, i9, i13); gMix(v, i2, i6, i10, i14); gMix(v, i3, i7, i11, i15)
        gMix(v, i0, i5, i10, i15); gMix(v, i1, i6, i11, i12); gMix(v, i2, i7, i8, i13); gMix(v, i3, i4, i9, i14)
    }

    // out = P(X xor Y) xor (X xor Y) [xor out]   (블록 = 64비트 워드 128개)
    private fun gBlock(x: LongArray, xo: Int, y: LongArray, yo: Int, out: LongArray, oo: Int, withXor: Boolean, r: LongArray, t: LongArray) {
        for (k in 0 until 128) { val w = x[xo + k] xor y[yo + k]; r[k] = w; t[k] = if (withXor) w xor out[oo + k] else w }
        for (i in 0 until 8) { val b = 16 * i; round16(r, b, b + 1, b + 2, b + 3, b + 4, b + 5, b + 6, b + 7, b + 8, b + 9, b + 10, b + 11, b + 12, b + 13, b + 14, b + 15) }
        for (i in 0 until 8) { val c = 2 * i; round16(r, c, c + 1, c + 16, c + 17, c + 32, c + 33, c + 48, c + 49, c + 64, c + 65, c + 80, c + 81, c + 96, c + 97, c + 112, c + 113) }
        for (k in 0 until 128) out[oo + k] = r[k] xor t[k]
    }

    fun id(password: ByteArray, salt: ByteArray, t: Int, m: Int, p: Int = 1, dkLen: Int = 32,
           secret: ByteArray = ByteArray(0), ad: ByteArray = ByteArray(0)): ByteArray {
        require(t >= 1 && p >= 1 && m >= 8 * p && dkLen >= 4) { "잘못된 Argon2 매개변수" }
        val mPrime = 4 * p * (m / (4 * p)); val q = mPrime / p; val seg = q / 4
        val h0 = Blake2b.hash(concat(le32(p), le32(dkLen), le32(m), le32(t), le32(0x13), le32(2),
            le32(password.size), password, le32(salt.size), salt, le32(secret.size), secret, le32(ad.size), ad), 64)
        val mem = LongArray(mPrime * 128)
        for (lane in 0 until p) for (i in 0 until 2) {
            val b = hPrime(concat(h0, le32(i), le32(lane)), 1024)
            val off = (lane * q + i) * 128
            for (k in 0 until 128) {
                var w = 0L
                for (j in 7 downTo 0) w = (w shl 8) or (b[8 * k + j].toLong() and 0xff)
                mem[off + k] = w
            }
        }
        val rr = LongArray(128); val tt = LongArray(128)
        val zero = LongArray(128); val input = LongArray(128); val addr = LongArray(128)
        fun nextAddr() {
            input[6]++
            gBlock(zero, 0, input, 0, addr, 0, false, rr, tt)
            gBlock(zero, 0, addr, 0, addr, 0, false, rr, tt)
        }
        for (pass in 0 until t) for (slice in 0 until 4) for (lane in 0 until p) {
            val indep = pass == 0 && slice < 2 // Argon2id: 처음 두 조각은 데이터 독립 주소
            var start = 0
            if (indep) { java.util.Arrays.fill(input, 0L); input[0] = pass.toLong(); input[1] = lane.toLong(); input[2] = slice.toLong(); input[3] = mPrime.toLong(); input[4] = t.toLong(); input[5] = 2L }
            if (pass == 0 && slice == 0) { start = 2; if (indep) nextAddr() }
            for (i in start until seg) {
                val col = slice * seg + i
                val cur = (lane * q + col) * 128
                val prev = (lane * q + (if (col == 0) q - 1 else col - 1)) * 128
                val j1: Long; val j2: Long
                if (indep) {
                    if (i % 128 == 0) nextAddr()
                    val a = addr[i % 128]; j1 = a and 0xFFFFFFFFL; j2 = a ushr 32
                } else { val a = mem[prev]; j1 = a and 0xFFFFFFFFL; j2 = a ushr 32 }
                val refLane = if (pass == 0 && slice == 0) lane else (j2 % p).toInt()
                val same = refLane == lane
                val size = if (pass == 0) {
                    if (slice == 0) i - 1 else if (same) slice * seg + i - 1 else slice * seg + (if (i == 0) -1 else 0)
                } else {
                    if (same) q - seg + i - 1 else q - seg + (if (i == 0) -1 else 0)
                }
                val x = (j1 * j1) ushr 32
                val y = (size.toLong() * x) ushr 32
                val rel = size - 1 - y.toInt()
                val startPos = if (pass == 0) 0 else if (slice == 3) 0 else (slice + 1) * seg
                val refCol = (startPos + rel) % q
                gBlock(mem, prev, mem, (refLane * q + refCol) * 128, mem, cur, pass != 0, rr, tt)
            }
        }
        val fin = LongArray(128)
        for (lane in 0 until p) { val off = (lane * q + q - 1) * 128; for (k in 0 until 128) fin[k] = fin[k] xor mem[off + k] }
        val bytes = ByteArray(1024)
        for (k in 0 until 128) for (j in 0 until 8) bytes[8 * k + j] = ((fin[k] ushr (8 * j)) and 0xff).toByte()
        return hPrime(bytes, dkLen)
    }
}
