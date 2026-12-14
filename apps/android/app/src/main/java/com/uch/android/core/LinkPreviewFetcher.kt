package com.uch.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

data class LinkPreview(
    val url: String,
    val domain: String,
    val title: String?,
    val description: String?,
    val imageUrl: String?,
) {
    fun toJsonString(): String = JSONObject().apply {
        put("url", url)
        put("domain", domain)
        put("title", title ?: JSONObject.NULL)
        put("description", description ?: JSONObject.NULL)
        put("imageUrl", imageUrl ?: JSONObject.NULL)
    }.toString()

    companion object {
        fun fromJson(raw: String?): LinkPreview? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val o = JSONObject(raw)
                LinkPreview(
                    url = o.getString("url"),
                    domain = o.getString("domain"),
                    title = o.optString("title").takeIf { it.isNotBlank() && it != "null" },
                    description = o.optString("description").takeIf { it.isNotBlank() && it != "null" },
                    imageUrl = o.optString("imageUrl").takeIf { it.isNotBlank() && it != "null" },
                )
            }.getOrNull()
        }
    }
}

/**
 * SSRF-safe public link preview metadata fetcher (IN-09, NFR-18).
 * Blocks localhost, private RFC1918, loopback, link-local, and cloud metadata endpoints.
 */
object LinkPreviewFetcher {
    private fun isPrivateOrBlockedHost(host: String): Boolean {
        val lower = host.lowercase()
        if (lower == "localhost" || lower.endsWith(".local") || lower.endsWith(".internal")) return true
        val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return true
        if (addrs.isEmpty()) return true
        return addrs.any { addr ->
            addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isAnyLocalAddress ||
                addr.isMulticastAddress ||
                addr.hostAddress?.startsWith("169.254.") == true ||
                addr.hostAddress?.startsWith("100.64.") == true
        }
    }

    suspend fun fetchPublicPreview(rawUrl: String): LinkPreview? = withContext(Dispatchers.IO) {
        val parsed = runCatching { URL(rawUrl.trim()) }.getOrNull() ?: return@withContext null
        val proto = parsed.protocol.lowercase()
        if (proto != "http" && proto != "https") return@withContext null
        val host = parsed.host ?: return@withContext null
        if (isPrivateOrBlockedHost(host)) return@withContext null

        val domain = host.removePrefix("www.")
        var title: String? = null
        var desc: String? = null
        var img: String? = null

        runCatching {
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 4000
                readTimeout = 4500
                setRequestProperty("User-Agent", "UCH-LinkPreview/0.3")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            try {
                if (conn.responseCode in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (loc != null) {
                        val nextUrl = URL(parsed, loc)
                        if (isPrivateOrBlockedHost(nextUrl.host)) return@runCatching
                    }
                }
                if (conn.responseCode in 200..299) {
                    val ctype = conn.contentType.orEmpty().lowercase()
                    if (ctype.contains("text/html") || ctype.contains("xhtml")) {
                        val html = conn.inputStream.bufferedReader().readText().take(90_000)
                        title = extractMeta(html, "og:title")
                            ?: extractMeta(html, "twitter:title")
                            ?: Regex("<title[^>]*>([\\s\\S]{1,180}?)</title>", RegexOption.IGNORE_CASE)
                                .find(html)?.groupValues?.get(1)?.let(::decodeHtmlEntities)?.trim()
                        desc = extractMeta(html, "og:description")
                            ?: extractMeta(html, "description")
                            ?: extractMeta(html, "twitter:description")
                        val rawImg = extractMeta(html, "og:image") ?: extractMeta(html, "twitter:image")
                        if (!rawImg.isNullOrBlank()) {
                            img = runCatching { URL(parsed, rawImg).toString() }.getOrNull()
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }

        LinkPreview(
            url = rawUrl.trim(),
            domain = domain,
            title = title,
            description = desc,
            imageUrl = img,
        )
    }

    private fun extractMeta(html: String, key: String): String? {
        val escaped = Regex.escape(key)
        val p1 = Regex("<meta[^>]+(?:property|name)=[\"']$escaped[\"'][^>]+content=[\"']([^\"']{1,300})[\"']", RegexOption.IGNORE_CASE)
        val p2 = Regex("<meta[^>]+content=[\"']([^\"']{1,300})[\"'][^>]+(?:property|name)=[\"']$escaped[\"']", RegexOption.IGNORE_CASE)
        val raw = (p1.find(html) ?: p2.find(html))?.groupValues?.get(1) ?: return null
        return decodeHtmlEntities(raw).trim().takeIf { it.isNotBlank() }
    }

    private fun decodeHtmlEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
}
