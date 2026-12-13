# NasDrop

Dateien, Fotos und Videos von überall auf die Festplatte an deiner **FRITZ!Box** hochladen – und
von dort ansehen oder herunterladen. Ohne Server, ohne Abo, ohne VPN.

- **Android-App**: Fotos & Videos oder beliebige Dateien auswählen – oder direkt aus der Galerie
  über *Teilen → NasDrop*. Uploads laufen im Hintergrund weiter und setzen nach einem
  Verbindungsabbruch dort fort, wo sie aufgehört haben.
- **Windows-App**: Dateien einfach ins Fenster ziehen.
- **Ordner durchsuchen**: Dateien öffnen (PDF, Bilder, Videos …), herunterladen, umbenennen, löschen.
- **Mehrere FritzBoxen**: z. B. die eigene und die der Eltern.

Die App verbindet sich direkt per **FTPS** (verschlüsselt) mit der FritzBox über deine
MyFRITZ!-Adresse. Die Zugangsdaten werden verschlüsselt nur auf dem Gerät gespeichert
(Android Keystore bzw. Windows DPAPI).

## FritzBox einrichten (einmalig)

1. **Benutzer anlegen** – *System → FRITZ!Box-Benutzer → Benutzer hinzufügen*
   - „Zugang auch aus dem Internet erlaubt“ anhaken
   - Berechtigung **nur** „Zugang zu NAS-Inhalten“ (Lesen und Schreiben), keine Einstellungsrechte
2. **Speicher freigeben** – *Heimnetz → USB / Speicher*: „Speicher (NAS) aktiv“ und
   „Zugriff über FTP aktiv“ einschalten.
3. **Internetzugriff** – *Internet → Freigaben → FRITZ!Box-Dienste*:
   „Internetzugriff auf USB-Speicher über FTPS“ einschalten (nur verschlüsselt) und den Port merken.
4. **Adresse** – *Internet → MyFRITZ!-Konto*: Dort steht die MyFRITZ!-Adresse (`xxxx.myfritz.net`).

In der App dann Adresse, Port, Benutzer und Passwort eintragen. Beim ersten Verbinden fragt die App,
ob sie dem Zertifikat der FritzBox vertrauen soll, und merkt es sich danach.

## Entwickeln

Kotlin + Compose Multiplatform, FTPS über Apache Commons Net.

| Modul        | Inhalt                                               |
|--------------|------------------------------------------------------|
| `shared`     | FTPS-Verbindung, Übertragungen, gesamte Oberfläche   |
| `androidApp` | Android-Start, Teilen-Menü, Hintergrund-Dienst       |
| `desktopApp` | Windows/Linux-Start, Drag & Drop                     |

```bash
./gradlew :androidApp:installDebug      # App aufs per USB angeschlossene Handy
./gradlew :desktopApp:run               # Desktop-App starten
./gradlew :desktopApp:packageMsi        # Windows-Installer (nur unter Windows)
```

Benötigt ein JDK 21+ (mit `javac`) und das Android SDK (API 37).

### Tests gegen einen lokalen FTPS-Server

```bash
python -m venv venv && venv/bin/pip install pyftpdlib pyopenssl
openssl req -x509 -newkey rsa:2048 -nodes -keyout test.pem -out test.pem -days 2 -subj "/CN=test"
mkdir -p ftproot && venv/bin/python testserver/ftps_server.py ftproot test.pem 2121 &
NASDROP_TEST_PORT=2121 NASDROP_TEST_ROOT=$PWD/ftproot ./gradlew :shared:desktopTest
```

## Lizenz

MIT
