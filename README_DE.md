# VideoTranscript

[中文](./README.md) · [English](./README_EN.md) · [Deutsch](./README_DE.md) · [Downloads](https://github.com/roclee2692/VideoTranscript/releases/latest) · [Installation der Erweiterung](./docs/EXTENSION_INSTALL.md) · [Self-Hosting](./docs/SELF_HOSTING.md)

VideoTranscript ist eine freie, lokal ausgerichtete Untertitelbibliothek für Bilibili und YouTube. Sie hilft bei der Entscheidung, ob ein Video sehenswert ist und welche Abschnitte sich lohnen. Untertitel und ausgewählte Kommentare lassen sich zu einem Prompt für ein KI-Werkzeug der eigenen Wahl zusammenstellen.

## Plattformen

| Plattform | Status | Einstieg |
|---|---|---|
| Android | Hauptplattform | ARM64-APK aus den [Releases](https://github.com/roclee2692/VideoTranscript/releases/latest); Android 8.0 (API 26) oder neuer. |
| Chrome / Edge | Experimentell | Chromium-ZIP auspacken und den Ordner mit `manifest.json` laden. `dist` entsteht beim lokalen Build und liegt nicht im Checkout. |
| Firefox | Experimentell | Firefox-ZIP nach [Anleitung](./docs/EXTENSION_INSTALL.md) temporär laden; nach einem Neustart erneut laden. |
| Web / Backend | Experimentell | SRT, WebVTT, JSON oder TXT im Browser importieren. Das optionale Backend erlaubt die Extraktion im Selbstbetrieb; Docker Compose bindet standardmäßig nur an `127.0.0.1:8765`. Siehe [Self-Hosting](./docs/SELF_HOSTING.md). |

## Bibliothek, KI und Export

- Auf Android lassen sich Untertitel durchsuchen, gruppieren, markieren und gemeinsam exportieren. Die Browseroberflächen speichern ihre Bibliothek lokal im jeweiligen Browserprofil.
- Texte für KI-Werkzeuge lassen sich ohne VideoTranscript-Konto und ohne API-Schlüssel vorbereiten. Das empfangende Werkzeug kann eigene Konten, Kosten und Eingabegrenzen haben.
- Die Tokenanzeige schätzt grob anhand der Zeichen. Die Aufteilung richtet sich nach der Textlänge und prüft nicht das Kontextlimit des Zielmodells.
- Android erzeugt SRT und WebVTT aus bereinigten Untertiteln; die Zeitgrenzen einzelner Einträge können sich ändern. Der Rohexport enthält die Quelldaten, die ein anderes Format haben können.
- JSON (Schema v1) tauscht Bibliothekseinträge aus, ist aber keine vollständige plattformübergreifende Sicherung. Vorhandene KI-Analysen können beim Import fehlen oder unbrauchbar sein. Quellbibliothek behalten und wichtige Analysen im Ziel separat prüfen.

## Nachweise und Beiträge

Release-Commit `11fc66e`: [Android CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687721) · [Extension CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264687813) · [Web / Backend / Docker CI](https://github.com/roclee2692/VideoTranscript/actions/runs/47264939683). Geprüft wurden Tests und Builds, nicht die Bedienung im Browser, ein neues Android-Gerät oder eine laufende Compose-Instanz. Der [historische Testbericht](./TEST_REPORT.md) bezieht sich auf v3.0.2 auf einem Redmi K80.

Projekt von [Raelon Veritas Lee](https://github.com/roclee2692). Siehe [Beiträge](./CONTRIBUTING.md), [GPL-3.0](./LICENSE) und [Drittanbieterlizenzen](./THIRD_PARTY_LICENSES.md).
