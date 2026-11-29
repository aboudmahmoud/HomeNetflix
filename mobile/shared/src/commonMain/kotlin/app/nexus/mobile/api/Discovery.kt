package app.nexus.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class FoundServer(val baseUrl: String, val info: SystemInfo)

/**
 * Finds Nexus servers on the local network by asking every address of the phone's own /24 subnet for
 * `/api/v1/system/info` on the Nexus port. A home network has at most 254 neighbours, so this takes a few seconds.
 */
object Discovery {
    const val PORT = 8420

    /** Normalizes "192.168.1.5", "pc-name:9000" or a full URL to "http://host:port/". Null if not an address. */
    fun normalize(input: String): String? {
        var text = input.trim()
        if (text.isEmpty()) return null
        if (!text.contains("://")) text = "http://$text"
        val scheme = text.substringBefore("://")
        if (scheme != "http" && scheme != "https") return null
        val authority = text.substringAfter("://").substringBefore('/').substringBefore('?')
        if (authority.isEmpty() || authority.any { it.isWhitespace() }) return null
        val hasPort = authority.lastIndexOf(':') > authority.lastIndexOf(']')
        return "$scheme://$authority${if (hasPort) "" else ":$PORT"}/"
    }

    suspend fun probe(baseUrl: String, client: HttpClient): SystemInfo? = runCatching {
        val response = client.get(baseUrl + "api/v1/system/info")
        if (response.status.isSuccess()) response.body<SystemInfo>() else null
    }.getOrNull()

    /** Scans [subnetPrefixes] (e.g. "192.168.1.") plus [extraHosts]; returns every server that answered. */
    suspend fun scan(subnetPrefixes: List<String>, extraHosts: List<String> = emptyList()): List<FoundServer> =
        withContext(Dispatchers.IO) {
            val client = NexusApi.defaultHttpClient(timeoutMs = 1_500)
            try {
                val hosts = (extraHosts + subnetPrefixes.flatMap { prefix -> (1..254).map { "$prefix$it" } }).distinct()
                val gate = Semaphore(48)
                coroutineScope {
                    hosts.map { host ->
                        async {
                            gate.withPermit {
                                val url = "http://$host:$PORT/"
                                probe(url, client)?.let { FoundServer(url, it) }
                            }
                        }
                    }.awaitAll().filterNotNull().distinctBy { it.info.serverId }
                }
            } finally {
                client.close()
            }
        }
}
