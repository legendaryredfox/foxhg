plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        // Emulator tests only (Apache-2.0, not shipped): runs a libretro core to play a ROM and read its RAM, see EmulatorDriver.
        jvmTest.dependencies {
            implementation(libs.libretro.kmp)
        }
    }
}

// libretro-kmp loads the core through JNA, which JDK 24 and later wants told about.
val emulatorPackage = "**/core/emulator/**"

tasks.named<Test>("jvmTest") {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    exclude(emulatorPackage)
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)
}

// The English SoulSilver ROM has the layout of the HeartGold one: the same tests run on it, with FOXHG_ROM set to it. Skipped when it is not there.
val soulSilverRom = file(System.getenv("FOXHG_ROM_IPGE") ?: rootProject.file("roms/soulsilver-IPGE.nds"))

fun Test.onSoulSilver() {
    environment("FOXHG_ROM", soulSilverRom.path)
    val rom = soulSilverRom
    onlyIf("there is a SoulSilver ROM at $rom") { rom.exists() }
}

val soulSilverTest = tasks.register<Test>("soulSilverTest") {
    description = "Runs the tests that read a real ROM on SoulSilver."
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvmTest.testClassesDirs
    classpath = jvmTest.classpath
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    include("**/*RealRom*")
    exclude(emulatorPackage)
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)
    onSoulSilver()
}

// A libretro core keeps global state and cannot be loaded twice in one process: every emulator test class gets its own JVM.
// emulatorSetup makes the saved games the others start from (once: they are kept in build/emulator-saves), then emulatorTest runs the rest.
fun Test.emulatorTask(include: String, exclude: String? = null) {
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvmTest.testClassesDirs
    classpath = jvmTest.classpath
    include(include)
    exclude?.let { exclude(it) }
    forkEvery = 1
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // what they do depends on the ROM, the core and the environment, which Gradle does not track
    outputs.upToDateWhen { false }
}

val emulatorSetup = tasks.register<Test>("emulatorSetup") {
    description = "Makes the saved games of the emulator tests (plays the new game on a ROM that starts in a Poke Mart)."
    emulatorTask("**/core/emulator/Make*SaveEmulatorTest*")
}

val emulatorTest = tasks.register<Test>("emulatorTest") {
    description = "Runs the tests that boot a ROM on the DeSmuME libretro core (each class in its own JVM, some at the same time)."
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)
    emulatorTask(emulatorPackage, exclude = "**/core/emulator/Make*SaveEmulatorTest*")
    dependsOn(emulatorSetup)
}

val soulSilverEmulatorSetup = tasks.register<Test>("soulSilverEmulatorSetup") {
    description = "Makes the saved games of soulSilverEmulatorTest."
    emulatorTask("**/core/emulator/Make*SaveEmulatorTest*")
    onSoulSilver()
    mustRunAfter(emulatorTest)
}

val soulSilverEmulatorTest = tasks.register<Test>("soulSilverEmulatorTest") {
    description = "Plays SoulSilver: the version its scripts see, roamers, a toolbox patch and a new save. With FOXHG_ROM set to it, emulatorTest runs all the others."
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)
    emulatorTask("**/core/emulator/GameVersionBranchEmulatorTest*")
    include("**/core/emulator/RoamersInGameEmulatorTest*", "**/core/emulator/ReusableTms*", "**/core/emulator/MapWaterInGameEmulatorTest*", "**/core/emulator/NewSaveInGameEmulatorTest*")
    onSoulSilver()
    dependsOn(soulSilverEmulatorSetup)
}

tasks.named("check") { dependsOn(emulatorTest, soulSilverTest, soulSilverEmulatorTest) }
