# Changelog

Alle nennenswerten Änderungen an diesem Repository.

## Prüfstand 26.11.2026

Automatisch geprüft für den Build dieses Stands:

| Prüfung | Ergebnis |
|---|---|
| `scripts/smoke_test.ps1` | 13 von 13 Prüfungen grün (2 × `skip`: Filmpalast per DNS-Sperre) |
| MegaKino `yg_token`-Handshake | Startseite 65983 B, Detailseite enthält `film_main` |
| KKiste-POST-Suche | 150326 B, Treffer `hokum` enthalten |
| `plugins.json` ↔ `.cs3` | 7 von 7 Hashes identisch, lokal und auf `raw.githubusercontent.com` |
| Versionen | aniworld 3, filmpalast 6, kinox 5, kkiste 6, megakino 7, sto 9, streamcloud 11 |

Noch offen: **Anbietertest auf dem Gerät** für alle neun Provider
(CloudStream → Einstellungen → Erweiterungen → Anbieter testen). Ergebnis nach
dem Lauf hier nachtragen – besonders für MegaKino (Startseite, Film, Serie),
KKiste (Suche, Stream-Start) sowie Movie2K und KinoKing (Suche, Laden,
Stream-Start je Hoster).

## 2026-12-13

### Verbessert

- Hoster-Auflösung vereinheitlicht: KinoKing, Movie2K, Kinox, DevideoSrc und
  MeineCloud verwenden jetzt durchgehend den gemeinsamen Resolver.
- Mehrstufige Hoster- und iframe-Ketten werden rekursiv mit Schleifen- und
  Tiefenschutz aufgelöst.
- Trailer- und Nicht-Stream-Filter greift nun auch bei nachgelagerten Mirrors
  und DevideoSrc-Quellen.
- Movie2K übernimmt Staffelnummern korrekt, dedupliziert Episoden pro Staffel
  und sortiert Serien nach Staffel und Folge.
- MegaKino-Quellenerfassung ist wieder vollständig mit Android API 21
  kompatibel.
- Live-Smoke-Tests um AniWorld-Mirrors und Kinox erweitert; DNS-Sperren werden
  getrennt von tatsächlichen Parserfehlern ausgewiesen.

### Providerstatus

- AniWorld `.to`, `.cc` und `.cx`, KKiste, SerienStream, MegaKino, Movie2K,
  KinoKing und Kinox live verifiziert.
- Kinox wieder als verfügbar markiert.
- StreamCloud als nicht verfügbar markiert, da `.date` nicht auflöst und `.to`
  eine Domain-Parkseite ist.
- Ähnlich benannte HDFilme-Domains wegen abweichender Struktur beziehungsweise
  fehlendem DNS nicht ungeprüft als Mirrors übernommen.

### Qualitätssicherung

- Pluginversionen aller betroffenen Module erhöht.
- Vollständiger Gradle-Build einschließlich Debug, Release und Android-Lint
  erfolgreich.
- Öffentliche Pluginliste und Artefakt-Hashes neu erzeugt.

## Unveröffentlicht

- **AniWorld: Stream-Links durch Cloudflare-Turnstile-CAPTCHA blockiert
  (Stand 01.12.2026)**: Der Hoster-Endpunkt `GET /r?t=…` liefert keinen 302
  mehr, sondern ein JS-Gate (`frameBridge`/`handoff`). Die Episodenseite setzt
  `data-redirect-gate-tier="turnstile"` (Cloudflare Turnstile, Sitekey
  `0x4AAAAAAAFBgO3lxH3LL-jC`) plus Altcha – die Auflösung passiert nur im
  Browser nach gelöstem CAPTCHA. Browser-Browsing (Suche, Serien, Episodentitel,
  Poster) funktioniert; **Stream-Links lassen sich in einem Plugin nicht
  automatisch auflösen.** `loadLinks` erkennt das Gate jetzt und meldet es
  sauber statt still „0 Links". Betroffen sind alle Mirrors (`.to`/`.cc`/`.cx`).
- **AniWorld-Fix (0 Links)**: `absolute()` nutzt für absolute Pfade nur noch
  die **Origin** der Basis. Vorher verdoppelte `loadSeason` den Pfad
  (`…/anime/x` + `/anime/x/staffel-1/episode-1`), sodass die Episoden-URLs auf
  eine 404-Seite zeigten und `loadLinks` keine `[data-play-url]` mehr fand
  (Rückgabe `false`, 0 Links). Jetzt bleiben die Episoden-URLs korrekt.
- **AniWorld-Feinschliff**: Episoden werden jetzt aus `tr.episode-row`
  (`onclick="window.location='…/episode-M'"` + `.episode-title-ger`/`-eng`)
  gelesen statt aus `a[href*=/episode-]` – dadurch erscheinen die echten
  Episodentitel. Poster nutzt das Portrait-Bild
  `img[data-src*='/media/images/channel/']` statt des Querformat-`og:image`
  (Backdrop). `loadLinks` liest die Hoster-URL jetzt aus dem
  `Location`-Header von `GET /r?t=…` (`allowRedirects = false`), weil nicehttp
  in `.url` die angefragte `/r`-Adresse statt des Redirect-Ziels zurückgibt –
  vorher kamen dadurch 0 Links an.
- **AniWorld komplett auf „V2" umgebaut**: Der Relaunch (Laravel + Vue) hat die
  DLE-Struktur entfernt – `div.carousel`, `div.coverListItem` und
  `table.seasonEpisodesList` existieren nicht mehr, `POST /ajax/search` antwortet
  mit HTTP 404 (Ursache für „Antwort der Suche nicht lesbar" und
  „no working mirror"). Neu: `ensureBase` prüft auf `show-card`/`/anime/`;
  `getMainPage` nutzt `/beliebte-animes` (`a.show-card`), `/animes`
  (`li.series-item > a`) und `/neue-episoden` (`table.new-episodes-table`);
  `search` ruft die HTML-Suche `GET /suche?term=…&type=shows` (`a.show-cover`)
  auf; `load` liest `h1`, `og:image`/`img[src*=/media/images/channel/]`,
  `meta[name=description]`, `a[href*=/staffel-]` und Episoden je Staffelseite;
  `loadLinks` löst je Hoster `data-play-url="/r?t=…"` per Redirect (302) zur
  Hoster-URL auf. `seriesRootOf` verarbeitet jetzt relative `/anime/…`-Links.
- **Neuer Provider `hdfilme`**: Katalog und Suche kommen aus dem serverseitigen
  HTML von `hd-filme.today` (Karten `a.cv`). Filme nutzen das
  `devideosrc.co/custom/movie/tt…`-Embed; Serien bekommen je Episode ein
  `custom/serial/tt…/{season}/{episode}`, gebaut aus der IMDb-ID und der
  `episodi`-Liste (`season_number`/`episode_number`). Beide Formen werden über
  den vorhandenen `shared/DevideoSrc.kt` aufgelöst (`hdfilme.ceo` leitet auf
  `hd-filme.today` weiter).
- **`shared/MeineCloudClick.kt`**: neuer Aggregator-Extraktor für
  `meinecloud.click` (`._player-mirrors li[data-link]`). KinoKing hat den Hoster
  bisher als Aggregator verworfen; jetzt werden die dahinterliegenden Streams
  aufgelöst.
- **`shared/ExtractorRegistry.kt` erweitert**: `VidStack`, `ByseSX`,
  `DoodLaExtractor`, `DoodToExtractor` und `Supervideo` ergänzt (jetzt 20
  Extraktoren). Alle zehn Provider registrieren damit denselben vollständigen
  Satz; KinoKings frühere Einzelregistrierung von Supervideo ist entfallen.
- **Neue Provider `movie2k` und `kinoking`**: beide lesen die Hoster-Links aus
  dem serverseitigen HTML (Movie2K `loadMirror('…')`/`option[value]`, KinoKing
  `const SERVERS = [...]` bzw. `allEpisodesData` je Episode) und normalisieren
  die Pfade, die das Seiten-JavaScript umschreibt (`/d/` → `/e/` für Vinovo,
  Firestream, Doodstream, dsvplay; Voe-Kurzlink; Vidoza `/embed-`).
- **`shared/Vinovo.kt`**: Extraktor für `vinovo.to` (MP4-URL über
  `POST /api/file/url/{code}` mit `meta[name=token]` und `video[data-base]`),
  gemeinsam genutzt statt als Modulkopie. In `standardExtractors()`
  aufgenommen, damit Movie2K und KinoKing ihn ohne Zusatzcode registrieren.
- **Quellenprüfung durchgeführt**: Aether ist eine Next.js-Client-Shell ohne
  Server-Daten (Extension-API 403), Kinoger hätte parsebare Kataloge, aber nur
  JS-Player (Byse, fsst, dropload); anime-loads.org scheitert an DDoS-Guard,
  moflix-stream.xyz an Cloudflare. Für alle vier ist **kein** Plugin ausgeliefert.
- **Trailer-Filter zentralisiert** (`shared/StreamFilter.kt`): verworfen werden
  YouTube, Vimeo, Dailymotion, Facebook/Instagram/TikTok, Nicht-HTTP-Schemata
  sowie Hoster-Einträge mit Label „Trailer“/„Teaser“. Geprüft wird an **beiden**
  Stufen des `HosterResolver` – Start-URL und Vorschalt-iframe.
  Beleg: die KKiste-Detailseite liefert 6 Hoster, davon 1 YouTube-Trailer; der
  wäre vorher als abspielbare Quelle erschienen.
- `HosterResolver` reicht jeden Stream nur einmal durch (Dubletten über mehrere
  Hoster-Einträge).
- **`shared/ExtractorRegistry.kt`**: die Standard-Extraktoren stehen einmal
  zentral; alle zehn Plugins registrieren sie über einen Aufruf. KKiste,
  AniWorld und Kinox hatten **gar keine** Extraktoren registriert, obwohl ihre
  Stream-Pfade über `loadExtractor` laufen.
- `smoke_test.ps1` liest jetzt die Hoster-Listen so, wie die Provider sie lesen,
  und meldet „n Hoster, davon m Trailer“ – ein Strukturbruch fällt damit vor dem
  Gerätetest auf.
- **Manifest-Fehler behoben**: `aniworld` nutzte `tvTypes = "AnimeMovies"` und
  `sto` `"Series"` – beides sind keine gültigen `TvType`-Werte (richtig:
  `AnimeMovie`, `TvSeries`). Die Plugins waren damit keinem Typ-Filter zuordenbar.
- **`HosterResolver` zentralisiert**: lag sechsmal als Kopie in den Modulen, jetzt
  einmal in `shared/` und per Gradle-Source-Set in allen sechs Modulen eingebunden.
- **`shared/Requests.kt`**: gemeinsamer Netzwerk-Layer mit `USER_AGENT`-Header,
  deaktiviertem Antwort-Cache und einem Retry bei 403/429/503.
- **Fehler statt leerer Listen**: `search` und `load` werfen bei nicht erreichbarer
  Quelle `ErrorLoadingException` mit Provider-Präfix. „Nichts gefunden“ und
  „Quelle kaputt“ sind damit unterscheidbar. `getMainPage` bleibt bewusst defensiv.
- **Monitor** prüft jetzt die real genutzten Domains (u. a. `megakino29.com`,
  `1megakino.cc`, `kkiste-io.com`), inklusive Marker-Prüfung im HTML und
  Token-Handshake für MegaKino. Offene Ausfall-Issues werden bei Erholung
  automatisch geschlossen.
- **CI**: Gradle-Cache aktiviert und ein Hash-Gegencheck zwischen `plugins.json`
  und den `.cs3`-Dateien ergänzt (verhindert `Extension hash mismatch`).
- **Smoke-Test** deckt MegaKino (Start + Detail, mit Token-Handshake), die
  KKiste-POST-Suche und eine AniWorld-Detailseite ab.
- `repo.json`-Beschreibung nennt nicht mehr das entfernte Burning Series.
- README: **Google** als empfohlenen DoH-Resolver dokumentiert. Cloudflare löst
  `kkiste-io.ink` nicht auf – dort greift der DoH-Resolver, nicht der Provider.
  Domain-Liste um `kkiste-io.ink` und `megakino29.com` erweitert, plus Hinweis
  „bei leerer Quelle zuerst den Resolver wechseln“.
- **MegaKino reaktiviert** (v5/v6, Status 1): Der Provider zielt jetzt auf
  `megakino29.com` (DataLife Engine, Template `popcornie-dark`). Streams stehen
  pro Hoster als Iframe mit `data-src` in der Detailseite, Serien als
  `select#ep1…epN`. Der alte `gxplayer`-Pfad entfällt damit vollständig.
- `megakino29.com` schützt jede Seite mit einem `yg_token`-Cookie-Handshake
  (15 Minuten gültig). Ohne Token liefert der Server nur ein 243-Byte-Stub
  (`location.replace(...)`); der Provider holt den Token vorab und erneuert ihn
  bei Bedarf automatisch.
- **MegaKino-Mirror `1megakino.cc`** (Template `megaKino`): Hoster-Ziele stehen
  als `span[data-link]` (devideosrc/Vidara/VOE/FrStream). Nur Startseite,
  Detailseiten und Streams – die Suche ist dort durch Cloudflare-Turnstile
  gesperrt (HTTP 403) und liefert eine leere Liste.
- `megakino28.top` wird bewusst nicht unterstützt: eigene Plattform mit
  VOE-Klon als einziger Quelle.
- Fehlerbehandlung: alle Provider fangen HTTP-/Parse-Fehler ab, statt eine
  Exception an die App durchzureichen.
- `ExtractorLinkType.M3U8` für devideosrc-Quellen gesetzt.
- IMDb-IDs werden an die App übergeben (`addImdbId`), wo sie bereits im HTML stehen.
- Domain-Failover mit Inhaltsprüfung zusätzlich für AniWorld (`.to`, `.cc`, `.cx`)
  und KKiste (`kkiste-io.ink`, `kkiste-io.com`).
- `HosterResolver` in allen aktiven Providern: VOE-Kurzlinks werden normalisiert,
  Vorschalt-Seiten (z. B. Vidara) über ihren iframe aufgelöst.
- Burning Series entfernt: der Code war eine Kinox-Kopie und passte nicht zur
  bs.to-Engine der aktuellen Seite.
- GitHub Actions: Build und Deployment auf den `builds`-Branch in einem Commit
  (verhindert `Extension hash mismatch`).
- Täglicher Monitor-Workflow prüft die Erreichbarkeit aller Quellen.
- LICENSE (MIT), `.editorconfig`, CHANGELOG ergänzt.

## 2026-11-22

- Neuer Provider **Filmpalast** (Suche über `/search/title/`, direkte Hoster-Links).
- Filmpalast: Sterne-Icons nicht mehr als Poster, Serien-Episoden zu einem
  Serientreffer gruppiert.
- Filmpalast: `data-player-url` wird gelesen, VOE-Kurzlink normalisiert.
- s.to und StreamCloud: Hoster-Embeds über `JsUnpacker` entpackt, HLS mit
  `Referer` ausgeliefert (behebt `ERROR_CODE_IO_BAD_HTTP_STATUS`).
- Startseiten für s.to, StreamCloud und KKiste.
- StreamCloud: echte Folgentitel für die gerenderte Staffel.
- Kinox, Burning Series und MegaKino vorübergehend als „Down“ markiert.
- README auf Zweck und Installation gekürzt, `docs/` entfernt.
