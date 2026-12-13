package com.icebergg.cs3.shared

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor

/**
 * Zentrale Auflösung der Hoster-Kette für alle Provider dieses Repositories.
 *
 * **Gemeinsame Quelle**: Diese Datei wird per Gradle-Source-Set in alle
 * Plugin-Module eingebunden (siehe `sourceSets` in den jeweiligen
 * `build.gradle.kts`). Vorher lag sie sechsmal als Kopie in den Modulen – eine
 * Änderung an der Hoster-Kette musste also an sechs Stellen erfolgen.
 *
 * Ablauf:
 *  1. **Direkter Hoster** – z. B. `https://voe.sx/e/abc123`. Hier genügt [loadExtractor].
 *  2. **VOE-Kurzformat** – `https://voe.sx/abc123` (ohne `/e/`). Der Extractor
 *     erwartet das Langformat, deshalb wird umgeschrieben.
 *  3. **Vorschalt-Seite** – z. B. `https://vidara.to/e/abc123`. Die Seite enthält
 *     selbst keinen Stream, sondern setzt per HTML einen iframe auf den echten
 *     Hoster. Dieser iframe wird ausgelesen und erneut aufgelöst.
 *
 * Bewusst **nicht** enthalten ist ein eigener Entschlüssler für den
 * VOE-JSON-Payload. Dafür ist der Voe-Extractor der App zuständig.
 */
object HosterResolver {

    private const val MAX_DEPTH = 4

    /** VOE-Kurzlink: `voe.sx/abc123` -> `voe.sx/e/abc123`. */
    private val voeShort = Regex("""^(https?://(?:www\.)?voe\.(?:sx|com|to))/([A-Za-z0-9]{6,})$""")

    private val iframeRegex = Regex("""(?is)<iframe[^>]+src\s*=\s*["']([^"']+)["']""")

    /**
     * Löst [url] vollständig auf und gibt die gefundenen Links über [callback] aus.
     *
     * @return `true`, wenn mindestens eine Quelle gefunden wurde.
     */
    suspend fun resolve(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = resolveInternal(
        url = url,
        referer = referer,
        subtitleCallback = subtitleCallback,
        callback = callback,
        label = null,
        visited = HashSet(),
        depth = 0,
    )

    private suspend fun resolveInternal(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
        label: String?,
        visited: MutableSet<String>,
        depth: Int,
    ): Boolean {
        val normalized = normalize(url)

        // Trailer und Nicht-Streams (YouTube & Co.) fliegen hier raus - zentral,
        // damit kein Provider sie versehentlich als Quelle ausliefert.
        if (!StreamFilter.isPlayable(normalized, label)) {
            println("[HosterResolver] verworfen, kein Stream: $url")
            return false
        }
        if (depth >= MAX_DEPTH || !visited.add(normalized)) {
            println("[HosterResolver] Kette abgebrochen (Tiefe/Schleife): $normalized")
            return false
        }

        // Derselbe Stream taucht haeufig mehrfach auf (Hoster + Klon). Nur die
        // erste Fundstelle durchreichen.
        val emitted = HashSet<String>()
        val deliver: (ExtractorLink) -> Unit = { link ->
            if (emitted.add(link.url)) callback(link)
        }

        if (tryExtractor(normalized, referer, subtitleCallback, deliver)) return true

        val inner = runCatching { extractIframe(normalized) }.getOrNull()
        if (inner.isNullOrBlank() || inner == normalized) {
            println("[HosterResolver] keine Quelle in $url")
            return false
        }
        if (!StreamFilter.isPlayable(inner)) {
            println("[HosterResolver] Vorschalt-Ziel ist kein Stream: $inner")
            return false
        }
        println("[HosterResolver] iframe $url -> $inner")

        return resolveInternal(
            url = inner,
            referer = normalized,
            subtitleCallback = subtitleCallback,
            callback = deliver,
            label = null,
            visited = visited,
            depth = depth + 1,
        )
    }

    /** Schreibt VOE-Kurzlinks auf das vom Extractor erwartete Format um. */
    fun normalize(url: String): String {
        voeShort.find(url)?.let { m ->
            return "${m.groupValues[1]}/e/${m.groupValues[2]}"
        }
        return url
    }

    private suspend fun tryExtractor(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = runCatching {
        loadExtractor(url, referer, subtitleCallback) { callback(it) }
    }.getOrDefault(false)

    private suspend fun extractIframe(url: String): String? {
        val host = hostOf(url)
        val html = runCatching { app.get(url, referer = "https://$host/").text }.getOrNull()
            ?: return null

        val src = iframeRegex.find(html)?.groupValues?.get(1)?.trim() ?: return null
        if (src.isBlank()) return null

        val abs = when {
            src.startsWith("//") -> "https:$src"
            src.startsWith("/") -> "https://$host$src"
            src.startsWith("http") -> src
            else -> "https://$host/$src"
        }
        // Schema- und Domain-Pruefung liegt gebuendelt im StreamFilter.
        return abs.takeIf { it != url && StreamFilter.isPlayable(it) }
    }

    private fun hostOf(url: String): String =
        Regex("""^https?://([^/]+)""").find(url)?.groupValues?.get(1).orEmpty()
}
