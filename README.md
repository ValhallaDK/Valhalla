<div align="center">

<img src="https://raw.githubusercontent.com/ValhallaDK/Valhalla/refs/heads/valhalla/bootstrap/art/valhalla-emblem.webp" width="190" alt="ValhallaTV – gyldent V med nordisk knudeornament">

# ValhallaTV

**Dansk TV-app · Live TV, film, serier og sport**

*Dit TV. Dine kanaler. Dit Valhalla.*

[![Android TV](https://img.shields.io/badge/Android_TV-7.1%2B-24272D?style=flat-square&logo=android&logoColor=D4AF37)](https://github.com/ValhallaDK/Valhalla/tree/valhalla/bootstrap)
[![Development](https://img.shields.io/badge/Development-1.3.3-D4AF37?style=flat-square)](https://github.com/ValhallaDK/Valhalla/tree/valhalla/bootstrap)
[![License](https://img.shields.io/badge/License-GPL--3.0-24272D?style=flat-square)](LICENSE)

[Download & test](#download--test) · [Funktioner](#funktioner) · [Temaer](#nordisk-design) · [Rapportér en fejl](https://github.com/ValhallaDK/Valhalla/issues)

</div>

---

## Velkommen til ValhallaTV

ValhallaTV er en selvstændig dansk videreudvikling af en open source-medieafspiller til Android TV og Google TV. Appen samler dine egne IPTV-playlister, film, serier, TV-guide og sport i én brugerflade, der er skabt til at fungere med fjernbetjeningen.

Vores mål er en hurtig, overskuelig og personlig TV-oplevelse med nordisk design og særligt fokus på danske brugere – også på streamingbokse med begrænsede ressourcer, såsom Chromecast med Google TV.

## Funktioner

| Område | Hvad du får |
| --- | --- |
| **Live TV** | TV-guide, kanalpreview, favoritter, egne kanalgrupper og fleksibel sortering. |
| **IPTV** | Tilføj din egen M3U-playliste, Xtream Codes-forbindelse eller kompatible Stalker-portal. |
| **Intelligent EPG** | Kombinér din udbyders TV-guide med egne eller open source-EPG-kilder. |
| **Film og serier** | Biblioteker med plakater, beskrivelser, sæsoner, episoder og mulighed for at fortsætte afspilning. |
| **SportsHub** | Kampprogrammer, resultater, valgte hold og turneringer samt information om relevante TV-kanaler, hvor data findes. |
| **Sportsoversigt på startsiden** | Live sport og kommende udsendelser, med fokus på europæisk fodbold, NHL, skandinavisk ishockey, F1 og UFC. |
| **Dansk TV på startsiden** | Kommende programmer på danske kanaler. |
| **Multivisning** | Se op til fire livekanaler samtidig, afhængigt af boksens kapacitet og din udbyders forbindelsesgrænser. |
| **Optagelser og catch-up** | Optag programmer, sæt påmindelser og se tidligere udsendelser, hvor kilden understøtter det. |
| **Metadata** | TMDB-integration med brugerens egen API-nøgle; dansk metadata foretrækkes, engelsk som reserve, og originale titler bevares. |
| **Personlig opsætning** | Vælg de lande og kategorier, du vil se, skjul resten, og flyt flere kategorier ad gangen i din egen rækkefølge. |
| **Medieservere** | Understøttelse af egne biblioteker via bl.a. Plex, Jellyfin, Emby og Stremio. |

## Optimeret til TV-bokse

Udviklingen prioriterer hurtigere opstart, mere flydende navigation, kanalafspilning og lavere belastning fra store playlister.

I udviklingsversion **1.3.3** er EPG-behandlingen ændret, så programdata filtreres efter brugerens valgte kanaler, lande og kategorier. Open source-kilder vælges efter de synlige TV-lande, og den automatiske scanning efter kendte kanaler er fjernet fra førstegangsopsætningen.

En Xtream-udbyder kan stadig kræve download af en samlet XMLTV-fil; appen filtrerer derefter de relevante programdata. Forbedringernes faktiske hastighed afhænger af enheden, playlistens størrelse og udbyderen, og skal verificeres på fysisk TV-hardware.

## Nordisk design

ValhallaTV har sin egen visuelle identitet med gyldne detaljer, mørke overflader, nordiske ornamenter og tydeligt fokus til fjernbetjeningen.

<div align="center">
<table>
<tr>
<td align="center" width="50%"><img src="https://raw.githubusercontent.com/ValhallaDK/Valhalla/refs/heads/valhalla/bootstrap/app/src/main/res/drawable-nodpi/theme_preview_valhalla_gold.png" alt="Valhalla Gold temaforhåndsvisning"><br><b>Valhalla Gold</b></td>
<td align="center" width="50%"><img src="https://raw.githubusercontent.com/ValhallaDK/Valhalla/refs/heads/valhalla/bootstrap/app/src/main/res/drawable-nodpi/theme_preview_nordic_frost.png" alt="Nordic Frost temaforhåndsvisning"><br><b>Nordic Frost</b></td>
</tr>
<tr>
<td align="center"><img src="https://raw.githubusercontent.com/ValhallaDK/Valhalla/refs/heads/valhalla/bootstrap/app/src/main/res/drawable-nodpi/theme_preview_ragnarok.png" alt="Ragnarök temaforhåndsvisning"><br><b>Ragnarök</b></td>
<td align="center"><img src="https://raw.githubusercontent.com/ValhallaDK/Valhalla/refs/heads/valhalla/bootstrap/app/src/main/res/drawable-nodpi/theme_preview_bifrost.png" alt="Bifröst temaforhåndsvisning"><br><b>Bifröst</b></td>
</tr>
</table>
<sub>Illustrative temaforhåndsvisninger, ikke aktuelle skærmbilleder fra en TV-boks.</sub>
</div>

Derudover findes Odin’s Shadow, Danish Heritage samt Celestial Glass og Celestial Q. Vælg selv dit udtryk uden at skifte app.

## Download & test

> [!IMPORTANT]
> ValhallaTV er under aktiv udvikling. Der er endnu ingen officiel stabil udgivelse på GitHub Releases. Test-APK'er kan indeholde fejl, og fysisk enhedstest er en del af udviklingsarbejdet.

- [GitHub Releases](https://github.com/ValhallaDK/Valhalla/releases) – kommende officielle udgivelser.
- [GitHub Actions](https://github.com/ValhallaDK/Valhalla/actions) – automatiske builds og testresultater. Åbn en relevant ValhallaTV-udviklingskørsel og hent en tilgængelig APK-artifact, hvis den er offentliggjort.
- [Aktiv udviklingsbranch](https://github.com/ValhallaDK/Valhalla/tree/valhalla/bootstrap) – den nyeste ValhallaTV-kildekode.

**Systemkrav:** Android 7.1 (API 25) eller nyere. Appens primære målgruppe er Android TV og Google TV. Enheds- og afspilningskompatibilitet kan variere.

## Byg fra kildekoden

Brug JDK 17 og Android SDK Platform 35 (eller Android Studio).

```bash
git clone --branch valhalla/bootstrap https://github.com/ValhallaDK/Valhalla.git
cd Valhalla
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Debug-APK: `app/build/outputs/apk/debug/app-debug.apk`

ValhallaTV bruger sit eget Android-applikations-ID: `dk.valhallatv.app`. Hovedbranchen er foreløbig den oprindelige kodebase; den aktive ValhallaTV-udvikling findes i branchen `valhalla/bootstrap`.

## Feedback og udvikling

Har du fundet en fejl, eller har du en idé til en forbedring?

- [Opret en GitHub Issue](https://github.com/ValhallaDK/Valhalla/issues)
- [Se udviklingsplanen](https://github.com/ValhallaDK/Valhalla/tree/valhalla/bootstrap/docs/VALHALLATV_ROADMAP.md)

Angiv gerne appversion, enhedstype og hvad der skete. Del aldrig adgangskoder, IPTV-login, API-nøgler eller andre private oplysninger i fejlrapporter.

## Om indhold

ValhallaTV er en medieafspiller. Appen leverer, sælger eller distribuerer ikke TV-kanaler, film, serier eller IPTV-abonnementer. Brug kun playlister og indhold, du har ret til at tilgå.

## Licens og kreditering

ValhallaTV er baseret på [IMD TV](https://github.com/majorleeevil/imd-tv) af Jonathan Whittall (majorleeevil).

Oprindelig kode: Copyright (C) 2026 Jonathan Whittall. Den oprindelige [GPL-3.0-licens](LICENSE) og [NOTICE](NOTICE) er bevaret. ValhallaTV er et selvstændigt fork-projekt; det er ikke en officiel udgivelse fra IMD TV.

---

### English summary

**ValhallaTV** is an independent Danish Android TV and Google TV media-player project with Nordic themes, IPTV playlist management, selective EPG processing, film and series libraries, SportsHub and multi-view. It is actively developed by [ValhallaDK](https://github.com/ValhallaDK), based on IMD TV under GPL-3.0. No media content or subscriptions are provided.

<div align="center">

**VALHALLATV · DANSK TV-APP**

</div>
