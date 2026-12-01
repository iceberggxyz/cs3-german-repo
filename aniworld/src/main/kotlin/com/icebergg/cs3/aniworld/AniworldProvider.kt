package com.icebergg.cs3.aniworld

import com.icebergg.cs3.shared.HosterResolver
import com.icebergg.cs3.shared.Requests
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

/**
 * CloudStream-Provider für **AniWorld** (Animes und Episoden).
 *
 * Seit dem Relaunch auf „AniWorld V2“ (Laravel + Vue) hat sich die Struktur
 * komplett geändert. Die alten DLE-Klassen (`div.carousel`, `div.coverListItem`,
 * `table.seasonEpisodesList`) existieren nicht mehr, und `POST /ajax/search`
 * antwortet mit HTTP 404.
 *
 * Aktueller Aufbau (live geprüft am 01.12.2026):
 *
 * | Zweck | Aufruf |
 * |---|---|
 * | Startseite | `GET /` – Abschnitte mit `a.show-card` |
 * | Katalog | `GET /beliebte-animes`, `/animes`, `/neue-episoden` |
 * | Suche | `GET /suche?term=<begriff>&type=shows` (HTML, nicht JSON) |
 * | Serie | `GET /anime/<slug>` – `h1`, `meta[description]`, `a[href*=/staffel-]` |
 * | Staffel | `GET /anime/<slug>/staffel-N` – Episoden als `a[href*=/episode-]` |
 * | Episode | `GET /anime/<slug>/staffel-N/episode-M` |
 *
 * Die Hoster stehen **nicht** mehr als `<li data-link-target>` in der Seite,
 * sondern als `data-play-url="/r?t=<token>"` je Hoster. Ein `GET` auf diese
 * Adresse antwortet mit **302** und der Hoster-URL im `Location`-Header –
 * dahinter steckt dieselbe Auflösung, die auch der Browser nutzt
 * (`data-play-url` → `/r` → `voe.sx/e/…`).
 */
open class AniworldProvider : MainAPI() {
    override var mainUrl = "https://aniworld.to"
    override var name = "AniWorld"
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie)

    override val hasMainPage = true
    override var lang = "de"

    private var baseResolved = false

    /**
     * Katalogseiten statt Startseite: deren Karten sind stabil und liefern
     * direkt Serien (die Startseite mischt Hero-Slider, Kalender und Community).
     *
     * `hasNext = false`: Die Seiten paginieren nicht per `?page=`, endloses
     * Nachladen würde dieselben Einträge wiederholen.
     */
    override val mainPage = mainPageOf(
        "/beliebte-animes" to "Beliebt",
        "/animes" to "Alle Animes",
        "/neue-episoden" to "Neue Episoden",
    )

    /**
     * Probiert die Mirrors durch. Marker ist `show-card` bzw. `/anime/` – der
     * alte `carousel`-Marker existiert seit dem Relaunch nicht mehr und ließ
     * die Prüfung dauerhaft scheitern.
     */
    private suspend fun ensureBase(): String {
        if (baseResolved) return mainUrl
        for (mirror in MIRRORS) {
            val html = Requests.text("$mirror/") ?: continue
            if (html.contains("show-card") || html.contains("/anime/")) {
                mainUrl = mirror
                baseResolved = true
                println("[AniWorld] base=$mirror")
                return mainUrl
            }
            println("[AniWorld] $mirror liefert kein erwartetes HTML")
        }
        baseResolved = true
        println("[AniWorld] no working mirror, fallback=$mainUrl")
        return mainUrl
    }

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest,
    ): HomePageResponse {
        val base = ensureBase()
        val url = if (page <= 1) "$base${request.data}" else "$base${request.data}?page=$page"

        val document = Requests.doc(url, referer = "$base/")
            ?: return newHomePageResponse(request.name, emptyList())

        // Jede Katalogseite hat ihre eigene Karten-Auszeichnung:
        //   /beliebte-animes -> a.show-card (Bildkarte)
        //   /animes          -> li.series-item > a (reine Textliste A-Z)
        //   /neue-episoden   -> Tabelle new-episodes-table (Links auf Episoden)
        val items = document.select(
            "a.show-card[href], a.show-cover[href], " +
                "li.series-item > a[href], table.new-episodes-table a[href*=/anime/]"
        )
            .mapNotNull { it.toCard(base) }
            .distinctBy { it.url }

        println("[AniWorld] ${request.name} -> ${items.size} Einträge")
        return newHomePageResponse(request.name, items, hasNext = false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val base = ensureBase()
        val encoded = URLEncoder.encode(query, "UTF-8")

        // HTML-Suche, kein JSON: /ajax/search existiert seit V2 nicht mehr.
        val document = Requests.doc(
            "$base/suche?term=$encoded&type=shows",
            referer = "$base/suche",
        ) ?: throw ErrorLoadingException(
            "[AniWorld] Suche fehlgeschlagen: $base nicht erreichbar"
        )

        // Trefferkarten sind a.show-cover; generischer Fallback nur, falls
        // AniWorld die Klasse erneut umbenennt.
        val cards = document.select("a.show-cover[href]")
            .ifEmpty { document.select("a[href^=/anime/]") }

        return cards
            .mapNotNull { it.toCard(base) }
            .distinctBy { it.url }
    }

    /**
     * Karte aus Suche oder Katalog. Die Quell-Anker sind relativ
     * (`/anime/<slug>`), deshalb wird zuerst absolut gemacht und dann
     * auf den Serien-Stamm (`/anime/<slug>`) gekürzt.
     *
     * Titel kommt je nach Seitentyp aus `img[alt]` (Bildkarten) oder aus dem
     * Anchor-Text (A-Z-Liste, Episoden-Tabelle). Poster nur, wenn ein `<img>`
     * vorhanden ist.
     */
    private fun Element.toCard(base: String): TvSeriesSearchResponse? {
        val rawHref = attr("href").trim()
        if (!rawHref.contains("/anime/")) return null

        val href = seriesRootOf(absolute(rawHref, base)) ?: return null

        val image = selectFirst("img")
        val title = image?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
            ?: text().trim().takeIf { it.isNotBlank() && it.length < 120 }
            ?: href.substringAfterLast('/').replace('-', ' ')
                .takeIf { it.isNotBlank() }
            ?: return null

        val poster = absoluteOrNull(
            image?.attr("src")?.ifBlank { image.attr("data-src") },
            base,
        )

        return newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
            this.posterUrl = poster
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val base = ensureBase()
        val seriesUrl = seriesRootOf(url) ?: url

        val document = Requests.doc(seriesUrl, referer = "$base/")
            ?: throw ErrorLoadingException("[AniWorld] Detailseite nicht erreichbar: $seriesUrl")

        val title = document.selectFirst("h1")?.text()?.substringBefore(" · ")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw ErrorLoadingException("[AniWorld] Titel nicht gefunden: $seriesUrl")

        // Portrait-Poster steckt im <img data-src="/media/images/channel/...">
        // (das `src` ist nur ein Platzhalter-GIF). og:image ist der breite
        // Backdrop und daher nur Notfall-Fallback.
        val poster = absoluteOrNull(
            document.selectFirst("img[data-src*='/media/images/channel/']")?.attr("data-src")
                ?: document.selectFirst("img[src*='/media/images/channel/']")?.attr("src")
                ?: document.selectFirst("meta[property='og:image']")?.attr("content"),
            base,
        )
        val plot = document.selectFirst("meta[name=description]")?.attr("content")?.trim()
        val year = document.selectFirst("a[href^=/jahr/]")?.text()?.trim()?.toIntOrNull()
        val tags = document.select("a[href^=/genre/]")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() && it.length < 30 }
            .distinct()
        val actors = document.select("a[href^=/schauspieler/]")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val seasons = document.select("a[href*=/staffel-]")
            .mapNotNull { seasonNumberOf(it.attr("href")) }
            .distinct()
            .sorted()

        val episodes = seasons.flatMap { season -> loadSeason(seriesUrl, season) }
        println("[AniWorld] $seriesUrl -> ${seasons.size} Staffeln, ${episodes.size} Episoden")

        return newTvSeriesLoadResponse(title, seriesUrl, TvType.TvSeries, episodes) {
            this.posterUrl = poster
            this.plot = plot
            this.year = year
            this.tags = tags
            addActors(actors)
        }
    }

    /** Episoden einer Staffel. Eine defekte Staffelseite bricht die Serie nicht ab. */
    private suspend fun loadSeason(seriesUrl: String, season: Int): List<com.lagradost.cloudstream3.Episode> {
        val document = Requests.doc("$seriesUrl/staffel-$season", referer = seriesUrl) ?: return emptyList()

        // Episoden sind Tabellenzeilen mit onclick-Navigation und Titelzellen:
        //   <tr class="episode-row" onclick="window.location='/anime/<slug>/staffel-N/episode-M'">
        //     <th class="episode-number-cell">1</th>
        //     <td class="episode-title-cell">
        //       <strong class="episode-title-ger" title="...">Titel</strong>
        //       <span class="episode-title-eng">...</span>
        //   </td></tr>
        val rows = document.select("tr.episode-row")
        if (rows.isNotEmpty()) {
            return rows.mapNotNull { row ->
                val href = Regex("""window\.location\s*=\s*'([^']+)'""")
                    .find(row.attr("onclick"))?.groupValues?.get(1)?.trim()
                    ?: return@mapNotNull null
                val number = Regex("""/episode-(\d+)""").find(href)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null

                val name = row.selectFirst(".episode-title-ger")?.text()?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: row.selectFirst(".episode-title-eng")?.text()?.trim()
                        ?.takeIf { it.isNotBlank() }
                    ?: "Episode $number"

                newEpisode(absolute(href, seriesUrl)) {
                    this.season = season
                    this.episode = number
                    this.name = name
                }
            }.distinctBy { it.data }
        }

        // Fallback für eine ältere Struktur, in der Episoden noch echte Links waren.
        return document.select("a[href*=/episode-]")
            .mapNotNull { anchor ->
                val href = anchor.attr("href").trim()
                val number = Regex("""/episode-(\d+)""").find(href)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null

                val name = anchor.text().trim()
                    .takeIf { it.isNotEmpty() && it.toIntOrNull() == null }
                    ?: "Episode $number"

                newEpisode(absolute(href, seriesUrl)) {
                    this.season = season
                    this.episode = number
                    this.name = name
                }
            }.distinctBy { it.data }
    }

    /**
     * Hoster einer Episode über `data-play-url` auflösen.
     *
     * `/r?t=<token>` antwortet mit 302 zum Hoster; CloudStreams Client folgt dem
     * Redirect, deshalb ist `response.url` bereits die Hoster-Adresse.
     */
    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val document = Requests.doc(data, referer = mainUrl)
            ?: throw ErrorLoadingException("[AniWorld] Episode nicht erreichbar: $data")

        // Seit dem V2-Relaunch schuetzt AniWorld die Hoster-Aufloesung mit einem
        // Cloudflare-Turnstile-Captcha (data-redirect-gate-tier). Der Browser
        // loest das per JS im player-prepare-Modal (POST an /r mit Turnstile-Token).
        // Bester Plugin-Ansatz: den /r-Request ueber CloudflareKiller (echter
        // WebView) laufen lassen, damit Turnstile ausgestellt wird und der 302
        // zum Hoster kommt. Beta: klappt nur, wenn Turnstile ohne Interaktion besteht.
        val gateTier = document.selectFirst("#episode-redirect-gate-root")
            ?.attr("data-redirect-gate-tier")?.trim()
        val gateActive = !gateTier.isNullOrBlank() && gateTier != "none"
        val cfKiller = if (gateActive) CloudflareKiller() else null
        if (gateActive) {
            println("[AniWorld] Gate aktiv (tier=$gateTier) – versuche WebView/CloudflareKiller")
        }

        val entries = document.select("[data-play-url]")
        println("[AniWorld] loadLinks data=$data entries=${entries.size}")
        if (entries.isEmpty()) {
            println("[AniWorld] keine Hoster auf $data (Struktur geändert?)")
            return false
        }

        var found = false
        for (entry in entries) {
            val playUrl = entry.attr("data-play-url").trim()
            if (playUrl.isBlank()) continue

            val provider = entry.attr("data-provider-name").trim()
            val language = entry.attr("data-language-label").trim()

            val target = absolute(playUrl, mainUrl)
            val hosterUrl = resolveHosterTarget(target, data, cfKiller)

            println("[AniWorld] hoster=$provider lang=$language target=$target -> $hosterUrl")
            if (hosterUrl.isNullOrBlank()) {
                println("[AniWorld] $provider: Redirect fehlgeschlagen ($playUrl)")
                continue
            }

            var ok = HosterResolver.resolve(hosterUrl, data, subtitleCallback) { callback(it) }
            if (!ok) {
                // Zweiter Versuch ohne Referer - manche Hoster pruefen ihn streng.
                ok = HosterResolver.resolve(hosterUrl, null, subtitleCallback) { callback(it) }
            }
            println("[AniWorld] $provider resolved=$ok")
            if (ok) found = true
        }
        println("[AniWorld] loadLinks found=$found")
        return found
    }

    /**
     * Loest `/r?t=<token>` zur Hoster-URL auf.
     *
     * Bei aktivem Gate (Cloudflare-Turnstile) wird der Request zuerst ueber
     * [CloudflareKiller] (echter WebView) geschickt, damit Cloudflare die
     * Challenge ausstellen kann. Klappt das nicht, greifen die normalen
     * Redirect-Versuche (302-Location bzw. gefolgter Redirect).
     */
    private suspend fun resolveHosterTarget(
        target: String,
        referer: String,
        cfKiller: CloudflareKiller?,
    ): String? {
        if (cfKiller != null) {
            val viaWebView = runCatching {
                app.get(target, referer = referer, interceptor = cfKiller).url
            }.getOrNull()
            if (!viaWebView.isNullOrBlank() && viaWebView.startsWith("http") &&
                !viaWebView.contains("/r?t=")
            ) {
                println("[AniWorld] CloudflareKiller -> $viaWebView")
                return viaWebView
            }
            println("[AniWorld] CloudflareKiller ohne Ziel, Fallback auf Redirect")
        }

        val location = runCatching {
            app.get(target, referer = referer, allowRedirects = false).headers["Location"]
        }.getOrNull()
        location?.takeIf { it.isNotBlank() }?.let { return absolute(it.trim(), target) }

        return runCatching { app.get(target, referer = referer, allowRedirects = true).url }
            .getOrNull()?.takeIf { it.isNotBlank() && !it.contains("/r?t=") }
    }

    // ------------------------------------------------------------- Helfer

    /** `/anime/<slug>/staffel-1` -> `/anime/<slug>` (immer absolut). */
    private fun seriesRootOf(href: String): String? {
        val match = Regex("""(https?://[^/]+/anime/[^/?#]+)""").find(href) ?: return null
        return match.groupValues[1]
    }

    private fun seasonNumberOf(href: String): Int? =
        Regex("""/staffel-(\d+)""").find(href)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * Baut aus [path] eine absolute URL. Bei einem absoluten Pfad (`/…`) zaehlt
     * nur die **Origin** von [base] - sonst wuerde ein bereits gesetzter Pfad in
     * [base] doppelt angehaengt (z. B. `…/anime/x` + `/anime/x/…`).
     */
    private fun absolute(path: String, base: String): String {
        val origin = originOf(base)
        return when {
            path.startsWith("http") -> path
            path.startsWith("//") -> "https:$path"
            path.startsWith("/") -> origin + path
            else -> "$origin/$path"
        }
    }

    private fun originOf(url: String): String =
        Regex("""^https?://[^/]+""").find(url)?.value ?: url.trimEnd('/')

    private fun absoluteOrNull(path: String?, base: String): String? {
        if (path.isNullOrBlank()) return null
        return absolute(path.trim(), base).takeIf { it.startsWith("http") }
    }

    companion object {
        /**
         * Live getestet (23.11.2026): `.to`, `.cc` und `.cx` liefern dieselbe Seite,
         * `.sx`/`.gs`/`.cam` lösen nicht auf, `.tv`/`.ws` brechen die Verbindung ab.
         */
        private val MIRRORS = listOf(
            "https://aniworld.to",
            "https://aniworld.cc",
            "https://aniworld.cx",
        )
    }
}
