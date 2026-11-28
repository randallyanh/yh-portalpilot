// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.randallyanh.portalpilot"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.randallyanh.portalpilot"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Lets people pick the app's language in Android 13+ settings (English, 简体中文).
    androidResources {
        generateLocaleConfig = true
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        // Deliberately on API 36 for now: apps targeting 37 need a runtime permission for
        // local-network access, which gateway login pages use. To be evaluated, not bumped blindly.
        disable += setOf("OldTargetApi", "GradleDependency")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // No Google dependency metadata blob in the APK (keeps builds reproducible, F-Droid friendly).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// The app itself has no dependencies at all. JUnit is only used for tests on the computer.
dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Compiler warnings are errors too: deprecated calls must be deliberate (and annotated).
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked", "-Werror"))
}
