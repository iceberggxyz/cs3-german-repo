// Versionsnummer des Plugins als Ganzzahl.
version = 7

// Gemeinsame Quellen (HosterResolver/Requests/Registry) mitnutzen.
android {
    sourceSets["main"].java.srcDir(rootProject.file("shared/src/main/kotlin"))
}

cloudstream {
    language = "de"
    description = "Kinox - deutsche Filme und Serien (benoetigt DNS over HTTPS)"
    authors = listOf("IceBERGG")

    /**
     * Status:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Nur Beta
     */
    status = 1
    tvTypes = listOf("Movie", "TvSeries")

    iconUrl = "https://www.google.com/s2/favicons?domain=https://kinox.to&sz=%size%"
}
