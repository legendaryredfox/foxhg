import org.jetbrains.compose.desktop.application.dsl.TargetFormat

val appVersion = "0.7.0"

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core"))
            implementation(compose.desktop.currentOs)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.swing)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
        }
    }
}

compose.resources {
    packageOfResClass = "io.github.legendaryredfox.foxhg.app.resources"
    generateResClass = always
}

compose.desktop {
    application {
        mainClass = "io.github.legendaryredfox.foxhg.app.MainKt"
        jvmArgs += "--enable-native-access=ALL-UNNAMED"
        // Java's own limit is a quarter of the machine's memory: too much on a big one, tight on a small one. The tests run in 512 MB.
        jvmArgs += "-Xmx2g"
        // extra JVM flags for `:app:run`, e.g. scripts/live-click-test.sh points user.home at a temporary folder
        System.getenv("FOXHG_JVM_ARGS")?.takeIf { it.isNotBlank() }?.let { jvmArgs += it.split(" ") }

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi, TargetFormat.Dmg)
            packageName = "foxhg"
            packageVersion = appVersion
            description = "Nintendo DS Pokémon ROM editor."
            modules("java.prefs")
            linux {
                menuGroup = "Development"
                appCategory = "Development"
                shortcut = true
                iconFile.set(project.file("icons/foxhg-512.png"))
            }
            windows {
                iconFile.set(project.file("icons/foxhg.ico"))
            }
            macOS {
                iconFile.set(project.file("icons/foxhg.icns"))
            }
        }
    }
}

// the window shows the version, read from this resource
tasks.named<ProcessResources>("jvmProcessResources") {
    // the version is an input of the task, or a changed version would keep the old file in build/
    inputs.property("appVersion", appVersion)
    filesMatching("version.properties") { expand("version" to appVersion) }
}

// the version test compares what the window shows with the version declared here
tasks.withType<Test>().configureEach {
    systemProperty("foxhg.expectedVersion", appVersion)
    // tests read English texts whatever the language of the machine is (an app set to "system" follows FOXHG_LANG before the OS)
    environment("FOXHG_LANG", "en")
}

// The screens that show something of the version, on the English SoulSilver ROM. Skipped when it is not there.
val soulSilverRom = file(System.getenv("FOXHG_ROM_IPGE") ?: rootProject.file("roms/soulsilver-IPGE.nds"))

val soulSilverTest = tasks.register<Test>("soulSilverTest") {
    description = "Runs the tests of the encounter, static Pokémon and roamer screens on SoulSilver."
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvmTest.testClassesDirs
    classpath = jvmTest.classpath
    include("**/EncounterEditorEndToEndTest*", "**/ListEditorsUiEndToEndTest*", "**/RoamerEditorUiEndToEndTest*", "**/StaticEditorUiEndToEndTest*")
    environment("FOXHG_ROM", soulSilverRom.path)
    val rom = soulSilverRom
    onlyIf("there is a SoulSilver ROM at $rom") { rom.exists() }
}

tasks.named("check") { dependsOn(soulSilverTest) }
