plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version de l'appli (la « coque ») : trame/shell.json. Le contenu (trame/index.html) se met à jour sans réinstaller.
val shell = Regex("\\d+").find(rootDir.resolve("../trame/shell.json").readText())!!.value.toInt()

android {
    namespace = "fr.trame"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.trame"
        minSdk = 26
        targetSdk = 35
        versionCode = shell
        versionName = "1.$shell"
        buildConfigField("int", "SHELL", "$shell")
    }

    // Signature : clé fournie par la CI (secret GitHub ou clé gardée en cache), sinon clé de debug
    val ksPath = System.getenv("TRAME_KEYSTORE")
    signingConfigs {
        if (ksPath != null && file(ksPath).exists()) {
            create("perso") {
                storeFile = file(ksPath)
                storePassword = System.getenv("TRAME_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TRAME_KEY_ALIAS") ?: "trame"
                keyPassword = System.getenv("TRAME_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("perso") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { checkReleaseBuilds = false; abortOnError = false }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/web"))
}

// La page (trame/index.html) et son numéro de version sont copiés dans l'APK
val copyWeb by tasks.registering(Copy::class) {
    from(rootDir.resolve("../trame")) { include("index.html", "version.txt") }
    into(layout.buildDirectory.dir("generated/web"))
}
tasks.named("preBuild") { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
}
