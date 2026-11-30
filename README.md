# Cerberus Temp Channels

Kotlin-Plugin für [Cerberus TS](https://github.com/Cerberus-Labs-Technologies/Cerberus-TS-Framework), API 2.0, JDK 21. Ein Nutzer betritt den Erstellungs-Channel, erhält einen eigenen temporären Raum und wird dorthin verschoben. Leere Räume werden wieder gelöscht. Entwickelt von Cerberus Labs.

## Installation

1. Unter **Actions → Build plugin → erfolgreicher Lauf → Artifacts** `plugin-Linux` oder `plugin-Windows` herunterladen und entpacken. Beide enthalten ein JVM-Plugin für JDK 21.
2. `temp-channels-1.0.1.jar` im Framework unter **Plugins** hochladen und aktivieren. Ein Neustart ist nicht nötig. Bei Updates das alte Plugin zuerst deaktivieren/löschen; dessen Datenverzeichnis bleibt erhalten.
3. Standardmäßig legt das Plugin den permanenten Erstellungs-Channel **➕ Channel erstellen** an, falls kein eindeutig so benannter Channel existiert. Einen vorhandenen Channel kannst du per ID im Webinterface auswählen.
4. Erstellungs-Channel betreten: Du erhältst einen Raum **{Nickname}s Channel**, standardmäßig für zehn Clients. Beim erneuten Betreten wird dein vorhandener Raum wiederverwendet. Nach dem letzten Client wird der Raum nach 30 Sekunden gelöscht.

Der Bot benötigt den Framework-API-Stand `2.0.0-6be3006` oder einen kompatiblen neueren Stand. Bestehende Servergruppen und andere Channels werden nicht geändert oder gelöscht.

## Webinterface

Unter **Temp Channels** stehen Status, Erstellungs-Channel und verwaltete Räume mit Ersteller und Belegung. Einstellungen lassen sich direkt speichern und anwenden; die Datei wird dabei dauerhaft aktualisiert. Ungespeicherte Formulareingaben bleiben beim automatischen Aktualisieren der Anzeige erhalten.

- Erstellungs-Channel per ID oder eindeutigem Namen; optionale automatische Erstellung.
- Ziel-Parent, Namensvorlage, Standardlimit und Löschfrist für neue Räume.
- Obergrenze für die Channel-Anzahl, Cooldown und Ausnahmen für UIDs/Servergruppen.
- Optionale vorhandene Channelgruppe für den Ersteller.
- Automatik pausieren und Konfigurationsdatei neu laden.

Namen, Limits, Parent und Löschfristen bestehender Räume werden durch eine Einstellungsänderung nicht rückwirkend überschrieben. Ersteller können Namen und Limit ihres aktuellen Raums mit den folgenden Befehlen ändern.

## Befehle

| Befehl | Wirkung | Berechtigung |
| --- | --- | --- |
| `!temp` / `!temp info` | Zustand des Plugins | Keine zusätzliche |
| `!temp name Mein Raum` | Aktuellen eigenen Raum umbenennen | Ersteller oder `tempchannels.admin` |
| `!temp limit 5` | Nutzerlimit des aktuellen Raums ändern | Ersteller oder `tempchannels.admin` |
| `!temp limit 0` | Nutzerlimit aufheben | Ersteller oder `tempchannels.admin` |
| `!temp reload` | Konfiguration prüfen und neu laden | `tempchannels.admin` |

Alias: `!tempchannel`. Bei geändertem Framework-Befehlspräfix gilt dieser anstelle von `!`. Die lokale Konsole kann `temp info` und `temp reload` ausführen. Persönliche Channelaktionen benötigen einen verbundenen Voice-Client im betreffenden Raum. Ein gewöhnlicher Gast kann fremde Räume nicht über das Plugin ändern. Die Adminberechtigung stammt aus dem Framework-Rechtesystem.

Erstellerrechte über diese Befehle funktionieren ohne zusätzliche TeamSpeak-Channelgruppe. Wer auch die normalen TeamSpeak-Clientaktionen freischalten will, setzt `owner-channel-group-id` auf die passende vorhandene Gruppe. Bei fehlenden Zuweisungsrechten bleibt der Raum benutzbar; der Fehler wird protokolliert.

## Lebenszyklus und Löschschutz

- Seit **1.0.1** kehrt der eigene ServerQuery-Client nach der Channel-Erstellung und den Plugin-Aktionen in den aktuell als Default markierten Channel zurück. Vor dem Abgleichen wird ein dort zurückgelassener Query-Client ebenfalls zurückgeholt, damit er keine leeren Räume blockiert. Default-ID und eigene Client-ID werden frisch über `channellist -flags` und `whoami` ermittelt; Channel 1 wird nicht vorausgesetzt. HTTP Query benötigt diese Rückkehr nicht. Fehlgeschlagene Rückkehr wird vor der nächsten Verwaltung erneut versucht und als Statusfehler angezeigt. Die Korrektur funktioniert auch mit dem ursprünglichen Framework-API-Snapshot.

- Die Räume sind **echte temporäre TeamSpeak-Channels** mit einer serverseitigen Löschfrist. TeamSpeak räumt sie auch auf, wenn das Plugin pausiert, deaktiviert oder der Bot offline ist.
- Besitz wird vor dem Verschieben dauerhaft gespeichert und beim Wiederaktivieren/Neustart eingelesen. Gäste dürfen im Raum bleiben, wenn der Ersteller geht. Pro UID wird höchstens ein Raum verwaltet.
- Die Zuordnung enthält die virtuelle Server-UID und eine eindeutige Markierung in der Channelbeschreibung. Andere Server, wiederverwendete IDs und Channels mit geänderter Markierung, geändertem Parent oder umgewandeltem Channeltyp werden nicht übernommen oder gelöscht. Die Markierung deshalb nicht entfernen, solange das Plugin den Raum verwalten soll.
- Die zusätzliche Plugin-Bereinigung löscht ausschließlich eigene leere Räume, prüft die Markierung erneut und verwendet **`force=0`**. Ein während der Prüfung beigetretener Client verhindert die Löschung auf dem Server. Räume mit Unterchannels werden ebenfalls nicht gelöscht.
- Vor dem Verschieben werden aktuelle Client-UID, Datenbank-ID und Channel erneut geprüft. Schlägt die Erstellung, das Speichern oder Verschieben fehl, wird kein Client in einen ungespeicherten Raum verschoben; ein ungenutzter neu erstellter Raum wird soweit möglich ohne Zwang entfernt.
- Query-Clients und Framework-Musik-/Videobots sind automatisch ausgenommen. Externe Bots über UID oder Servergruppe ausnehmen. Fehlende Gruppendaten werden bei aktiven Gruppenausnahmen vorsichtig behandelt.
- Client-/Channel-Events stoßen Prüfungen an; zusätzlich wird alle fünf Sekunden abgeglichen. Dadurch funktioniert die Verwaltung auch ohne Event-Polling des Frameworks und mit WebQuery ohne Push-Events. `clientlist` kann durch Abonnementrechte eingeschränkt sein; der Query-Account muss die beteiligten Channels sehen können.

## Konfigurationsdateien

Unter **`data/plugins/temp-channels/`** (beziehungsweise unter dem eingestellten Framework-Datenverzeichnis):

- `config.yml`: Betreiber-Einstellungen; vorhandene Dateien werden bei Uploads nicht überschrieben.
- `channels.properties`: Atomar gespeicherte Besitzzuordnung. Bei einem Plugin-Update aufbewahren; eine beschädigte Datei führt zu einem Ladefehler, statt fremde Channels zu erraten.

```yaml
enabled: true
launcher-channel-id: 0
launcher-channel-name: '➕ Channel erstellen'
create-launcher: true
parent-channel-id: 0
channel-name-template: '{name}s Channel'
default-max-clients: 10
delete-delay-seconds: 30
max-channels: 25
creation-cooldown-seconds: 15
owner-channel-group-id: 0
ignore-server-group-ids: []
ignore-unique-ids: []
```

`launcher-channel-id: 0` sucht anhand des exakten Namens. Eine positive ID muss existieren; es wird kein Ersatz für eine fehlende feste ID angelegt. Mehrdeutige Namen führen zu einem Fehler. `parent-channel-id: 0` erstellt auf der Hauptebene. Die Vorlage ersetzt `{name}` und `{id}`; Namen werden auf 40 UTF-16-Zeichen begrenzt und bei Kollisionen mit einer Nummer ergänzt. Namen dürfen keine Steuerzeichen enthalten. Der Name des Erstellungs-Channels ist für Besitzer-Umbenennungen reserviert.

Limits: 0–100 Nutzer (0 = unbegrenzt), Löschfrist 5–3600 Sekunden, maximal 1–100 Räume, Cooldown 5–300 Sekunden. Der Cooldown gilt auch für wiederholte Rückkehrversuche über den Erstellungs-Channel. `enabled: false` stoppt neue Räume und die zusätzliche Plugin-Bereinigung; serverseitige Löschfristen bereits vorhandener temporärer Räume laufen weiter. Ungültige neue Einstellungen verändern die laufenden Regeln nicht.

## TeamSpeak-Rechte

Der authentifizierte Query-Account benötigt Serverinformationen/Server-UID, Client- und Channellisten, Channelinformationen/Beschreibungen sowie ausreichende Abonnementrechte. Hinzu kommen:

- `b_virtualserver_info_view`, `b_virtualserver_client_list`, `b_client_info_view`, `b_channel_info_view`, Beschreibungssichtbarkeit und ausreichendes `i_channel_subscribe_power`.
- `b_channel_create_temporary`, `b_channel_create_with_description`, `b_channel_create_with_maxclients`, ausreichendes `i_channel_create_modify_with_temp_delete_delay` und bei einem Parent `b_channel_create_child`/passende Tiefe.
- Genügend `i_client_move_power` für die zu verschiebenden Clients und Zugriff auf die Zielchannels.
- `b_channel_delete_temporary` sowie ausreichendes Löschrecht für die optionale Plugin-Bereinigung. Das Plugin fordert kein erzwungenes Löschen an.
- Für Erstellerbefehle `b_channel_modify_name`, `b_channel_modify_maxclients` und genügend `i_channel_modify_power`.
- Für die automatische Launcher-Erstellung `b_channel_create_permanent`; alternativ vorhandene Launcher-ID konfigurieren.
- Bei optionaler Gruppenzuweisung ausreichende Gruppen-Mitgliedschaftsrechte (`i_group_member_add_power`/`i_group_member_remove_power`).

Die tatsächlich nötigen Power-Werte hängen vom Server-Rechtesatz ab. Fehler erscheinen im Webstatus und im Bot-Log.

## Authentifizierte API

| Route | Zweck | Token-Scope |
| --- | --- | --- |
| `GET /api/plugins/temp-channels/status` | Status und Einstellungen | `GET /api/plugins/*` |
| `PUT /api/plugins/temp-channels/settings` | Alle bekannten Einstellungsfelder als JSON speichern/anwenden | `PUT /api/plugins/*` |
| `POST /api/plugins/temp-channels/reload` | Datei neu laden | `POST /api/plugins/*` |

Lesetokens können keine Einstellungen verändern. Es gibt keine API zum erzwungenen Löschen belegter Channels.

## Build und Tests

```sh
./gradlew clean build verifyIdeSources
```

Windows: `.\gradlew.bat clean build verifyIdeSources`. Ergebnis: `build/libs/temp-channels-1.0.1.jar`. Das Plugin-JAR enthält weder Framework-, Kotlin- noch Testklassen. JDK 21 verwenden; IntelliJ als Gradle-Projekt importieren und **Reload All Gradle Projects** ausführen. API und Quellen sind mit SHA-256-Prüfsummen fixiert. Der Workflow baut und testet auf Linux und Windows.

Die JUnit-Tests prüfen Erstellung/Wiederverwendung, Limits, Besitzerrechte, Löschrennen, dauerhafte Zuordnungen, Neustarts, Serverwechsel, Exceptions und die tatsächlich gebaute JAR-Datei. Die vollständige Integration mit Framework und Browser ist ebenfalls wiederholbar:

```sh
# JDK 21, installierte Playwright-Laufzeit und Chromium erforderlich.
node tools/check-integration.mjs /pfad/zum/framework/build/install/cerberus-ts/lib /pfad/zum/framework/web/node_modules/@playwright/test/index.mjs
```

`JAVA_HOME` wählt das JDK, `CERBERUS_BROWSER` optional die Chromium-Datei, `TEMP_TEST_PORT` den lokalen Testport (Standard 5182). Das Harness verbindet sich mit keinem externen TeamSpeak-Server. Prüfnachweise: [docs/validation.md](docs/validation.md).

MIT-Lizenz. Ausgangspunkt: Cerberus TS Plugin Template.
