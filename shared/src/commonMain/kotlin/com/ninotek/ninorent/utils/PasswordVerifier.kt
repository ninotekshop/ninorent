package com.ninotek.ninorent.utils

import com.ninotek.ninorent.platform.randomUuid

/**
 * Dấu kiểm mật khẩu (PBKDF2-HMAC-SHA256 + muối) lưu trên máy để đăng nhập khi không có mạng.
 * Không lưu mật khẩu gốc. Định dạng: v1, số vòng, muối, hash hex (ngăn bằng dấu đô-la).
 */
object PasswordVerifier {
    private const val ITERATIONS = 30000

    fun create(password: String): String {
        val salt = randomUuid().replace("-", "")
        return "v1\$$ITERATIONS\$$salt\$" + toHex(pbkdf2(password.encodeToByteArray(), salt.encodeToByteArray(), ITERATIONS))
    }

    fun verify(password: String, stored: String?): Boolean {
        if (stored.isNullOrBlank()) return false
        val parts = stored.split("$")
        // "v1$30000$salt$hash" tách thành ["v1", "30000", "salt", "hash"]
        if (parts.size != 4 || parts[0] != "v1") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val actual = toHex(pbkdf2(password.encodeToByteArray(), parts[2].encodeToByteArray(), iterations))
        return actual == parts[3]
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder()
        for (b in bytes) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 15])
        }
        return sb.toString()
    }

    internal fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        // Một khối 32 byte (dkLen = 32)
        var u = hmacSha256(password, salt + byteArrayOf(0, 0, 0, 1))
        val result = u.copyOf()
        for (i in 1 until iterations) {
            u = hmacSha256(password, u)
            for (j in result.indices) result[j] = (result[j].toInt() xor u[j].toInt()).toByte()
        }
        return result
    }

    internal fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        var k = if (key.size > 64) Sha256.hash(key) else key
        k = k.copyOf(64)
        val ipad = ByteArray(64) { (k[it].toInt() xor 0x36).toByte() }
        val opad = ByteArray(64) { (k[it].toInt() xor 0x5c).toByte() }
        return Sha256.hash(opad + Sha256.hash(ipad + message))
    }
}

internal object Sha256 {
    private val K = longArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    )
    private val INIT = longArrayOf(
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
    )

    private fun rotr(x: Int, n: Int): Int = (x ushr n) or (x shl (32 - n))

    fun hash(msg: ByteArray): ByteArray {
        val len = msg.size
        val total = ((len + 9 + 63) / 64) * 64
        val buf = ByteArray(total)
        msg.copyInto(buf)
        buf[len] = 0x80.toByte()
        val bitLen = len.toLong() * 8
        for (i in 0 until 8) buf[total - 1 - i] = (bitLen ushr (8 * i)).toByte()

        val h = IntArray(8) { INIT[it].toInt() }
        val w = IntArray(64)
        var off = 0
        while (off < total) {
            for (t in 0 until 16) {
                val o = off + 4 * t
                w[t] = ((buf[o].toInt() and 0xff) shl 24) or ((buf[o + 1].toInt() and 0xff) shl 16) or
                    ((buf[o + 2].toInt() and 0xff) shl 8) or (buf[o + 3].toInt() and 0xff)
            }
            for (t in 16 until 64) {
                val s0 = rotr(w[t - 15], 7) xor rotr(w[t - 15], 18) xor (w[t - 15] ushr 3)
                val s1 = rotr(w[t - 2], 17) xor rotr(w[t - 2], 19) xor (w[t - 2] ushr 10)
                w[t] = w[t - 16] + s0 + w[t - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
            var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (t in 0 until 64) {
                val bigS1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val t1 = hh + bigS1 + ch + K[t].toInt() + w[t]
                val bigS0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val t2 = bigS0 + maj
                hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
            off += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[4 * i] = (h[i] ushr 24).toByte()
            out[4 * i + 1] = (h[i] ushr 16).toByte()
            out[4 * i + 2] = (h[i] ushr 8).toByte()
            out[4 * i + 3] = h[i].toByte()
        }
        return out
    }
}
