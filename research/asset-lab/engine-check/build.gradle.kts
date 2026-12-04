plugins {
    kotlin("jvm") version "2.2.21"
    application
}
repositories { mavenCentral() }
dependencies { implementation("com.google.code.gson:gson:2.13.2") }
kotlin { jvmToolchain(21) }
kotlin.sourceSets.getByName("main").kotlin.srcDir("../../../core/asset-engine/src/main/kotlin")
application { mainClass.set("com.lunarmod.lab.EngineCheckKt") }
tasks.named<JavaExec>("run") { workingDir(rootProject.projectDir.parentFile.parentFile.parentFile) }
