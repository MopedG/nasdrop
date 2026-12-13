# Apache Commons Net: optional integrations that are not on Android.
-dontwarn org.apache.commons.net.**
# FTP directory listing parsers are looked up by name.
-keep class org.apache.commons.net.ftp.parser.** { *; }
