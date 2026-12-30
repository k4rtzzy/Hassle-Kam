import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secretProp(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(name)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.xpanmode.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.xpanmode.app"
        minSdk = 29          // Camera2 physical camera id (API 28+) + MediaStore scoped storage (API 29+)
        targetSdk = 34
        versionCode = 88
        versionName = "8.3.2"
    }

    // Release signing credentials are read from environment variables or local.properties (gitignored).
    // Rotating to a new keystore requires uninstalling older builds first.
    val customStoreFile = secretProp("XPAN_STORE_FILE")
    val customStorePass = secretProp("XPAN_STORE_PASSWORD")
    val customKeyAlias = secretProp("XPAN_KEY_ALIAS")
    val customKeyPass = secretProp("XPAN_KEY_PASSWORD")
    val hasCustomSigning = customStoreFile != null && customStorePass != null &&
        customKeyAlias != null && customKeyPass != null && file(customStoreFile).exists()

    signingConfigs {
        if (hasCustomSigning) {
            create("releaseExternal") {
                storeFile = file(customStoreFile!!)
                storePassword = customStorePass
                keyAlias = customKeyAlias
                keyPassword = customKeyPass
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            isJniDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            isJniDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasCustomSigning) {
                signingConfigs.getByName("releaseExternal")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    // Do not embed dependency metadata in the APK
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Strip unnecessary Kotlin metadata and version files from the APK
    packaging {
        resources {
            excludes += listOf(
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/com.android.tools/**",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "kotlin/**"
            )
        }
    }

    applicationVariants.all {
        val vName = versionName
        outputs.all {
            val out = this as? com.android.build.gradle.internal.api.BaseVariantOutputImpl
            out?.outputFileName = "Hassle Kam. $vName.apk"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
