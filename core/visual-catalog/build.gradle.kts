plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core:resource-kit"))
    testImplementation(libs.junit)
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
