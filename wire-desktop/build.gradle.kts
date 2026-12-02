import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

// Version de NewPipeExtractor : la CI passe la dernière publiée (-PnpeVersion=…)
val npeVersion = (project.findProperty("npeVersion") as String?)?.takeIf { it.isNotBlank() } ?: "v0.24.8"
// Version de l'appli : 1.0.<numéro de compilation> (macOS exige un premier chiffre ≥ 1)
val appVersion = (project.findProperty("appVersion") as String?)?.takeIf { it.isNotBlank() } ?: "1.0.0"

repositories {
    mavenCentral()
    google()
    maven("https://jitpack.io")
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:$npeVersion")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("uk.co.caprica:vlcj:4.8.3")
    implementation("org.json:json:20240303")
    implementation("net.sf.kxml:kxml2:2.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    // Synchronisation avec le téléphone : annonce sur le réseau local (mDNS)
    implementation("org.jmdns:jmdns:3.5.9")
}

kotlin {
    jvmToolchain(17)
}

val genDir = layout.buildDirectory.dir("generated/version")
val genVersion by tasks.registering {
    val v = appVersion
    val n = npeVersion
    outputs.dir(genDir)
    doLast {
        val f = genDir.get().file("fr/wire/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package fr.wire\n\nobject BuildInfo {\n    const val VERSION = \"$v\"\n    const val NPE = \"$n\"\n}\n")
    }
}
sourceSets.main { kotlin.srcDir(genDir) }
tasks.named("compileKotlin") { dependsOn(genVersion) }

compose.desktop {
    application {
        mainClass = "fr.wire.MainKt"
        jvmArgs += listOf("-Xmx1g")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "Wire"
            packageVersion = appVersion
            description = "Lecteur personnel : vidéos, musique, podcasts, radio"
            vendor = "Wire"
            modules("java.net.http", "java.sql", "jdk.unsupported", "java.naming", "jdk.crypto.ec", "jdk.httpserver", "java.logging")
            macOS {
                bundleID = "fr.wire.desktop"
                iconFile.set(project.file("icons/wire.icns"))
            }
            windows {
                menuGroup = "Wire"
                perUserInstall = true
                shortcut = true
                dirChooser = false
                upgradeUuid = "6a1f3c2e-8d4b-4f7a-9c21-5e0b7d3a9f14"
                iconFile.set(project.file("icons/wire.ico"))
            }
        }
    }
}
