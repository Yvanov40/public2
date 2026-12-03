plugins {
    id("com.android.application")
}

android {
    namespace = "fr.notes"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.notes.appli"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "1.0"
    }

    // Signature : clé fournie par la CI (gardée d'une compilation à l'autre), sinon clé de debug
    val ksPath = System.getenv("NOTES_KEYSTORE")
    signingConfigs {
        if (ksPath != null && file(ksPath).exists()) {
            create("perso") {
                storeFile = file(ksPath)
                storePassword = System.getenv("NOTES_KEYSTORE_PASSWORD")
                keyAlias = "notes"
                keyPassword = System.getenv("NOTES_KEYSTORE_PASSWORD")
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

    // L'interface est la même que la version web : le dossier notes/ du dépôt
    sourceSets["main"].assets.srcDirs("../../notes")

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
