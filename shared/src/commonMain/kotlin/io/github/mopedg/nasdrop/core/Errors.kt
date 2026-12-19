package io.github.mopedg.nasdrop.core

import org.apache.commons.net.ftp.FTPConnectionClosedException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Turns exceptions into short German messages a non-technical user can act on. */
fun Throwable.toUserMessage(): String = when (this) {
    is UntrustedCertificateException -> "Das Zertifikat der FritzBox wurde nicht bestätigt."
    is LoginFailedException ->
        "Anmeldung fehlgeschlagen. Stimmen Benutzername und Passwort, und darf der Benutzer aus dem Internet zugreifen?"
    is UnknownHostException -> "Adresse nicht gefunden. Bitte prüfe die MyFRITZ!-Adresse und deine Internetverbindung."
    is SocketTimeoutException, is ConnectException, is NoRouteToHostException ->
        "Die FritzBox antwortet nicht. Ist der Internetzugriff per FTPS aktiv und der Port richtig?"
    is SSLException -> "Die verschlüsselte Verbindung ist fehlgeschlagen (${message ?: "TLS"})."
    is FTPConnectionClosedException -> "Die FritzBox hat die Verbindung getrennt."
    is RemoteException -> when (code) {
        550 -> "Nicht gefunden oder keine Berechtigung."
        552 -> "Auf der Festplatte ist nicht genug Platz."
        else -> "Die FritzBox meldet: $message"
    }
    is DeleteFailedException -> {
        val name = RemotePath.name(path)
        val reason = (cause as? RemoteException)?.message?.takeIf { it.isNotBlank() } ?: "unbekannter Grund"
        if (isDirectory) {
            "Der Ordner „$name“ konnte nicht gelöscht werden. Er ist vielleicht geschützt (z. B. ein Ordner der " +
                "FritzBox selbst oder das Laufwerk) oder enthält Dateien, die die FritzBox nicht anzeigt. " +
                "Pfad: $path – Antwort der FritzBox: $reason"
        } else {
            "„$name“ konnte nicht gelöscht werden (Pfad: $path). Antwort der FritzBox: $reason"
        }
    }
    is SecurityException -> "Kein Zugriff mehr auf die Datei. Bitte wähle oder teile sie noch einmal."
    is java.io.FileNotFoundException -> "Die Datei wurde nicht gefunden – wurde sie gelöscht oder verschoben?"
    // Unexpected: keep the technical text, it is what helps when the user reports the problem.
    else -> "Unerwarteter Fehler (${this::class.simpleName ?: "?"}${message?.let { ": $it" } ?: ""})."
}

/** True if retrying (possibly on a fresh connection) has a chance to succeed. */
fun Throwable.isTransient(): Boolean = when (this) {
    is UntrustedCertificateException, is LoginFailedException -> false
    is DeleteFailedException -> (cause as? RemoteException)?.permanent == false
    is RemoteException -> !permanent
    is UnknownHostException -> true // mobile network may come back
    is java.io.FileNotFoundException -> false
    is IOException -> true
    else -> false
}
