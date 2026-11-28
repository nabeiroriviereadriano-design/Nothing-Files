import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signature release : keystore.properties (local) ou variables d'environnement (CI).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    keystoreProps.getProperty(key) ?: System.getenv(env)

android {
    namespace = "com.nothing.files"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nothing.files"
        minSdk = 26
        targetSdk = 35
        // En CI : versionCode = numéro de build, versionName = 1.0.<numéro> (voir build.yml).
        versionCode = (System.getenv("NF_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("NF_VERSION_NAME") ?: "1.0.0-dev"
        buildConfigField("String", "GITHUB_REPO", "\"nabeiroriviereadriano-design/Nothing-Files\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        create("dev") {
            storeFile = file("signing/dev.keystore")
            storePassword = "nothingfiles"
            keyAlias = "nothingfiles"
            keyPassword = "nothingfiles"
        }
        create("release") {
            val store = signingValue("storeFile", "NF_KEYSTORE")
            if (store != null) {
                storeFile = file(store)
                storePassword = signingValue("storePassword", "NF_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "NF_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "NF_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sans clé personnelle : clé de développement fixe du dépôt, pour que chaque
            // version s'installe par-dessus la précédente (même signature).
            signingConfig = if (signingValue("storeFile", "NF_KEYSTORE") != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("dev")
        }
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("dev")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

// Compilation du moteur Rust (ignorée avec -PskipRust, par ex. en CI où elle est faite avant).
val buildRust by tasks.registering(Exec::class) {
    group = "build"
    description = "Compile le moteur Rust pour Android via cargo-ndk"
    workingDir = rootProject.file("../engine")
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a", "-t", "armeabi-v7a", "-t", "x86_64",
        "--platform", "26",
        "-o", project.file("src/main/jniLibs").absolutePath,
        "build", "--release", "--features", "android"
    )
    onlyIf { !project.hasProperty("skipRust") }
}
tasks.named("preBuild") { dependsOn(buildRust) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
}
