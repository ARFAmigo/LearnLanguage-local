package dev.learnlang.app.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

class ApiException(val code: Int, message: String) : Exception(message)

/** Blocking HTTP client; call from Dispatchers.IO. */
class Api(private val baseUrl: String, private val token: String) {

    /** kind: "reading" (passage packs) or "part5" (standalone questions). */
    fun packs(limit: Int = 10, restore: Boolean = false, kind: String = "reading"): List<Pack> =
        AppJson.decodeFromString(request("GET", "/packs?limit=$limit&restore=$restore&kind=$kind"))

    /** Translations and option meanings for Part 5 questions already on the phone (#11). */
    fun zh(ask: ZhIn): List<ZhNote> =
        AppJson.decodeFromString(request("POST", "/zh", AppJson.encodeToString(ask)))

    fun part5Notes(ids: List<Int>): List<Part5Note> =
        AppJson.decodeFromString(request("POST", "/part5/notes", "{\"ids\": ${ids.joinToString(",", "[", "]")}}"))

    fun sync(body: SyncRequest): SyncResponse =
        AppJson.decodeFromString(request("POST", "/sync", AppJson.encodeToString(body)))

    /** Ask the Mac to generate packs tonight (only queued; the model runs when the Mac is free). */
    fun requestPacks(count: Int = 5) {
        request("POST", "/jobs/packs", "{\"count\": $count}")
    }

    /** Start, stop and watch question generation on the Mac (#18). */
    fun batchStatus(): MacBatch = AppJson.decodeFromString(request("GET", "/batch/status"))
    fun batchStart(): MacBatch = AppJson.decodeFromString(request("POST", "/batch/start"))
    fun batchStop(): MacBatch = AppJson.decodeFromString(request("POST", "/batch/stop"))
    fun batchSkipTonight(): MacBatch = AppJson.decodeFromString(request("POST", "/batch/skip-tonight"))
    fun batchResumeTonight(): MacBatch = AppJson.decodeFromString(request("POST", "/batch/resume-tonight"))

    fun dict(q: String): DictEntry = AppJson.decodeFromString(request("GET", "/dict?q=" + enc(q)))

    fun suggest(q: String): List<Suggestion> =
        AppJson.decodeFromString<SuggestResponse>(request("GET", "/dict/suggest?q=" + enc(q))).words

    fun addWord(word: String): Word =
        AppJson.decodeFromString(request("POST", "/words", AppJson.encodeToString(mapOf("word" to word))))

    private fun enc(s: String) = java.net.URLEncoder.encode(s.trim(), "UTF-8")

    fun placement(): PlacementTest = AppJson.decodeFromString(request("GET", "/placement"))

    fun words(since: String?): WordsResponse {
        val query = since?.let { "?since=" + URLEncoder.encode(it, "UTF-8") } ?: ""
        return AppJson.decodeFromString(request("GET", "/words$query"))
    }

    fun downloadAudio(id: Int, dest: java.io.File) {
        val conn = URL(baseUrl.trimEnd('/') + "/audio/$id").openConnection() as HttpURLConnection
        val temp = java.io.File(dest.parentFile, "audio-$id.tmp")
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 5000
            conn.readTimeout = 20000
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (conn.responseCode != 200) throw java.io.IOException("音檔尚未就緒")
            conn.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (temp.length() < 44 || temp.length() != conn.contentLengthLong || !temp.renameTo(dest))
                throw java.io.IOException("音檔下載不完整")
        } finally {
            conn.disconnect()
            temp.delete()
        }
    }

    private fun request(method: String, path: String, body: String? = null): String {
        val conn = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 5_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiException(code, "HTTP $code: ${text.take(200)}")
            return text
        } finally {
            conn.disconnect()
        }
    }
}
