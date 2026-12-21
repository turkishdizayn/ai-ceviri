package com.aiceviri.server

/** multipart gövdesindeki "model" alanını okur / değiştirir (baytlar korunur). */
object MultipartModel {
    private val regex = Regex("name=\"model\"\r\n(?:[^\r\n]*\r\n)*?\r\n([^\r\n]+)\r\n")

    fun read(body: ByteArray): String? =
        regex.find(String(body, Charsets.ISO_8859_1))?.groupValues?.get(1)?.trim()

    fun replace(body: ByteArray, old: String, new: String): ByteArray {
        val text = String(body, Charsets.ISO_8859_1)
        val match = regex.find(text) ?: return body
        val range = match.groups[1]!!.range
        return (text.substring(0, range.first) + new + text.substring(range.last + 1)).toByteArray(Charsets.ISO_8859_1)
    }
}
