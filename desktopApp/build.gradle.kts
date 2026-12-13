import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna.platform)
}

compose.desktop {
    application {
        mainClass = "io.github.mopedg.nasdrop.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "NasDrop"
            packageVersion = System.getenv("NASDROP_VERSION") ?: "0.1.0"
            description = "Dateien einfach auf die FRITZ!Box-Festplatte hochladen"
            vendor = "NasDrop"
            modules("java.naming", "jdk.crypto.ec", "jdk.unsupported")

            windows {
                menuGroup = "NasDrop"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "6f1d3c2a-8b4e-4f5a-9c7d-2e1b0a9f8d6c"
                // MSI versions must start with a major version > 0 and increase with every build.
                msiPackageVersion = System.getenv("NASDROP_MSI_VERSION") ?: "1.0.0"
            }
        }
    }
}
