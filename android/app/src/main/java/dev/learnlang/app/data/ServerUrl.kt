package dev.learnlang.app.data

/** A server address the app can use, and what was fixed in what the user typed (shown under the field). */
data class ServerUrl(val url: String, val fixes: List<String>)

private val LOCAL = setOf("127.0.0.1", "localhost", "10.0.2.2")

/**
 * Cleans up a typed server address. The usual mistakes made the app say only "離線" (#16):
 * no https:// in front, http:// for a Tailscale name (Android blocks plain http), a path such as /health,
 * or :8000 copied from the Mac (tailscale serve listens on the normal https port).
 */
fun normalizeServerUrl(input: String): ServerUrl {
    val fixes = mutableListOf<String>()
    var s = input.trim()
    if (s.isEmpty()) return ServerUrl("", emptyList())
    val schemeAt = s.indexOf("://")
    var scheme = if (schemeAt >= 0) s.substring(0, schemeAt).lowercase() else ""
    var rest = if (schemeAt >= 0) s.substring(schemeAt + 3) else s
    val slash = rest.indexOf('/')
    if (slash >= 0) {
        if (rest.substring(slash).trim('/').isNotEmpty()) fixes += "拿掉了後面的路徑（${rest.substring(slash)}），網址只要到主機名稱"
        rest = rest.substring(0, slash)
    }
    val host = rest.substringBefore(':').lowercase()
    val tailscale = host.endsWith(".ts.net")
    if (tailscale && rest.contains(':')) {
        fixes += "拿掉了 :${rest.substringAfter(':')}：Tailscale 網址不用加連接埠"
        rest = host
    }
    when {
        scheme.isEmpty() && host in LOCAL -> { scheme = "http"; fixes += "補上了 http://" }
        scheme.isEmpty() -> { scheme = "https"; fixes += "補上了 https://" }
        scheme == "http" && tailscale -> { scheme = "https"; fixes += "把 http:// 改成 https://：手機不允許沒有加密的連線" }
        scheme == "http" && host !in LOCAL -> fixes += "注意：http:// 沒有加密，手機會擋下；Tailscale 網址請用 https://"
    }
    return ServerUrl("$scheme://$rest", fixes)
}
