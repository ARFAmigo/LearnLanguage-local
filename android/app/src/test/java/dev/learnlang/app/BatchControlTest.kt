package dev.learnlang.app

import dev.learnlang.app.data.ApiException
import dev.learnlang.app.data.AppJson
import dev.learnlang.app.data.MacBatch
import dev.learnlang.app.data.describe
import dev.learnlang.app.data.detail
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class BatchControlTest {
    private val taipei = ZoneId.of("Asia/Taipei")

    @Test fun readsTheServerStatus() {
        val s = AppJson.decodeFromString(MacBatch.serializer(),
            """{"running":true,"waiting":false,"started_at":"2026-12-14T04:41:00+00:00",
               "until":"2026-12-14T16:41:00+08:00","made":12,"stopping":false,"last_finished_at":null}""")
        assertEquals("出題中：這一輪已出 12 題，最晚到 16:41", s.describe(taipei))
        assertEquals("正在停止：做完目前這一題就停。這一輪已出 12 題", s.copy(stopping = true).describe(taipei))
    }

    @Test fun idleAndWaiting() {
        assertEquals("目前沒有在出題。每晚 02:00 會自動出題", MacBatch().describe(taipei))
        assertEquals("已要求開始，等 Mac 啟動中", MacBatch(waiting = true).describe(taipei))
    }

    @Test fun skippingTonight() {
        val s = AppJson.decodeFromString(MacBatch.serializer(), """{"running":false,"skip_tonight":true}""")
        assertEquals("今晚 02:00–06:30 不出題，之後自動恢復", s.describe(taipei))
        assertEquals("正在停止：做完目前這一題就停。這一輪已出 3 題",
            s.copy(running = true, stopping = true, made = 3).describe(taipei))
    }

    @Test fun showsWhyTheMacSaidNo() {
        val e = ApiException(409, "HTTP 409: {\"detail\":\"Mac 的記憶體只剩 20%\"}")
        assertEquals("Mac 的記憶體只剩 20%", e.detail())
        assertNull(ApiException(500, "HTTP 500: Internal Server Error").detail())
    }
}
