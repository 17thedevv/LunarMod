plugins {
    kotlin("jvm") version "2.2.21"
}

repositories { mavenCentral() }

dependencies {
    implementation("com.google.code.gson:gson:2.13.2")
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin { jvmToolchain(21) }
kotlin.sourceSets.getByName("main").kotlin.srcDir("../../core/asset-engine/src/main/kotlin")

tasks.test { useJUnitPlatform() }
