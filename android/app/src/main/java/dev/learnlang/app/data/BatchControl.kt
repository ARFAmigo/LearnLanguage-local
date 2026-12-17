package dev.learnlang.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import java.time.ZoneId

/** Question generation on the Mac, from GET /batch/status (#18). Not saved on the phone. */
@Serializable
data class MacBatch(
    val running: Boolean = false,
    val waiting: Boolean = false,
    @SerialName("started_at") val startedAt: String? = null,
    val until: String? = null,
    val made: Int = 0,
    val stopping: Boolean = false,
    @SerialName("skip_tonight") val skipTonight: Boolean = false,   // (#36)
    val note: String? = null,
)

private fun clock(iso: String?, zone: ZoneId): String? = iso?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).let { t -> "%02d:%02d".format(t.hour, t.minute) } }
        .getOrNull()
}

/** One line for the card under the buttons. */
fun MacBatch.describe(zone: ZoneId = ZoneId.systemDefault()): String = when {
    running && stopping -> "正在停止：做完目前這一題就停。這一輪已出 $made 題"
    running -> "出題中：這一輪已出 $made 題" + (clock(until, zone)?.let { "，最晚到 $it" } ?: "")
    waiting -> "已要求開始，等 Mac 啟動中"
    skipTonight -> "今晚 02:00–06:30 不出題，之後自動恢復"
    else -> "目前沒有在出題。每晚 02:00 會自動出題"
}

/** The server's reason ("detail") from an error such as "HTTP 409: {\"detail\":\"…\"}". */
fun ApiException.detail(): String? = runCatching {
    AppJson.parseToJsonElement(message!!.substringAfter(": ")).jsonObject["detail"]!!.jsonPrimitive.content
}.getOrNull()
