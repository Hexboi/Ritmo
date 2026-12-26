plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Package the same texts distributed with the sources, including in offline builds.
val licenseDocuments = listOf(
    "LICENSE",
    "NOTICE",
    "THIRD-PARTY-NOTICES.md",
    "LICENSE-APACHE-2.0.txt",
    "LICENSE-DESUGAR.txt"
).map { rootProject.layout.projectDirectory.file(it) }

val licenseAssets = layout.buildDirectory.dir("generated/ritmoAssets")
val prepareLicenseAssets by tasks.registering(Sync::class) {
    // Sync alone silently skips missing files. Require every document.
    licenseDocuments.forEach { inputs.file(it) }
    from(licenseDocuments) { into("licenses") }
    into(licenseAssets)
}
tasks.named("preBuild") { dependsOn(prepareLicenseAssets) }

android {
    namespace = "it.timeapp"
    compileSdk = 36
    sourceSets["main"].assets.srcDir(licenseAssets)

    // Keep all supported languages available when switching offline.
    bundle {
        language { enableSplit = false }
    }

    defaultConfig {
        applicationId = "it.timeapp"
        minSdk = 23
        targetSdk = 36
        versionCode = 32
        versionName = "1.0.0"
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric loads resources for API 23 through 36 in the same worker.
            it.maxHeapSize = "1536m"
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
