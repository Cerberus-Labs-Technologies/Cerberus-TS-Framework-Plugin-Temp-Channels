# Temp-Channels-Prüfung

Geprüft am 30. November 2026 mit JDK 21 gegen Cerberus TS `6be3006`, API-Snapshot `2.0.0-6be3006`.

- Gradle-Build mit aktiver SHA-256-Abhängigkeitsprüfung und Quellenprüfung für 14 Abhängigkeiten.
- 35 erfolgreiche JUnit-Tests prüfen Erstellung/Wiederverwendung, mehrere Besitzer und gleichzeitige Sitzungen derselben UID, Namen, Limits, Ausnahmen, Cooldown, leere/belegte Räume und Löschrennen, persistierte Zuordnungen, fremde Server, wiederverwendete IDs, geänderte Channelmarkierungen/-typen/-Parents, fehlgeschlagene Erstellung/Moves/Dateischreibvorgänge und optionale Gruppenrechte.
- Protokolltests kontrollieren echte temporäre Flags, serverseitige Löschfrist, `force=0`, erneute Client-Identitätsprüfung, keine Löschung von Räumen mit Unterchannels und begrenzte editierbare Eigenschaften.
- Das tatsächlich gebaute JAR wurde per Upload-API im echten Framework aktiviert. Ein simulierter Server bestätigt Erstellungs-Channel, Raum, Move und optionale Besitzergruppe; Besitzerzuordnung liegt vor dem Neustart auf der Platte.
- Echte Framework-Chatverarbeitung prüft fremde Gastaktionen, Erstellerbefehle und Adminberechtigungen. Deaktivieren/Aktivieren erhält Besitzerrechte und Konfiguration. Erneuter Launcher-Beitritt verwendet denselben Raum; Aufräumen entfernt ausschließlich den leeren eigenen Raum.
- Browserprüfungen bei 1440, 768, 390 und 320 Pixel Breite. Reale Plugin-API-Daten, gespeicherte Webeinstellungen, erhaltene ungespeicherte Eingaben bei Polling, abgelehnte ungültige Einstellungen und Tokenrechte; keine Browserfehler.

Die Integration nutzt einen lokalen simulierten TeamSpeak-Query-Server. Kein Produktivserver wurde verändert. Die Query-Operationen wurden mit der mit TS6 ausgelieferten Hilfe für `clientlist`, `channelcreate`, `channelinfo`, `channeldelete`, `clientmove`, `channeledit` und `setclientchannelgroup` abgeglichen. Die native Löschfrist ist außerdem in der TeamSpeak-[Channel-Dokumentation](https://teamspeakdocs.github.io/PluginAPI/client_html/ar01s22s02.html) beschrieben. Ein abschließender Test mit dem konkreten TS6-Server und dessen Rechtesatz steht noch aus.

Wiederholbar über `tools/TempIntegration.java` und `tools/check-integration.mjs`, siehe README. Einzelprüfungen: [integration-validation.json](integration-validation.json). JUnit-Berichte liegen unter `build/reports/tests/test` und als CI-Build-Artefakt vor.

Regression 1.0.1: Der simulierte TS6-Server bewegt jetzt den eigenen Query-Client bei jeder Channel-Erstellung in den neuen Raum. Das Plugin holt ihn in den Default-Channel zurück, korrigiert auch fremde Moves und kann den Raum nach dem letzten Voice-Client ohne Zwang löschen. Vier zusätzliche Unit-Tests prüfen nicht auf 1 festgelegte Defaults, Default-Wechsel, HTTP Query und fehlgeschlagene Aktionen/Rückkehr. Die Integration läuft mit der bisherigen Framework-Distribution, sodass die Korrektur kein Framework-Update voraussetzt.
