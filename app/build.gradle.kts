import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Version: from -PdmtVersion=1.2.3 (the release workflow passes the tag), else the local default.
 * versionCode = major*1_000_000 + minor*1_000 + patch, so every tag sorts above the previous one.
 */
val appVersion: String = providers.gradleProperty("dmtVersion").orNull ?: "0.4.0"
val appVersionCode: Int = run {
    val m = Regex("""^(\d+)\.(\d{1,3})\.(\d{1,3})$""").matchEntire(appVersion)
        ?: error("dmtVersion must look like 1.2.3, got '$appVersion'")
    val (major, minor, patch) = m.destructured
    major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
}

/** Release signing comes only from the CI environment; the keystore is never in the repo. */
val releaseKeystore: String? = providers.environmentVariable("DMT_KEYSTORE_PATH").orNull

android {
    namespace = "io.github.jvytrbl.dmtranslator"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.jvytrbl.dmtranslator"
        minSdk = 29
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Frosted-glass blur for the tab bar and menus (Apache-2.0).
    implementation(libs.haze)
    implementation(libs.haze.blur)

    testImplementation(libs.junit)
}
