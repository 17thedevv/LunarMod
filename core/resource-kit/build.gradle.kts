plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(libs.gson)
    implementation(libs.tukaani.xz)
    compileOnly(libs.zstd.jni)
    testImplementation(libs.zstd.jni)
    testImplementation(libs.junit)
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    systemProperty("lunarmod.verifyLocalSamples", System.getProperty("lunarmod.verifyLocalSamples", "false"))
    systemProperty("lunarmod.localApkPath", System.getProperty("lunarmod.localApkPath", ""))
    systemProperty("lunarmod.localResourceTree", System.getProperty("lunarmod.localResourceTree", ""))
    systemProperty("lunarmod.generationEvidenceDir", System.getProperty("lunarmod.generationEvidenceDir", ""))
}
