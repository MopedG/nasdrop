plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.mopedg.nasdrop.shared"
        compileSdk = 37
        minSdk = 29
    }

    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            api(libs.compose.material3)
            api(libs.compose.icons.extended)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            api(libs.commons.net)
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                // Native Skia for the thumbnail tests (the app gets it from desktopApp).
                implementation(compose.desktop.currentOs)
            }
        }
    }
}
