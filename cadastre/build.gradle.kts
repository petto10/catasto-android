plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "it.catastoitalia.cadastre"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    packaging.resources.merges += setOf("META-INF/LICENSE", "META-INF/NOTICE.md")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.sqlite:sqlite-bundled:2.7.1")
    implementation("org.locationtech.jts:jts-core:1.20.0")
    implementation("org.locationtech.proj4j:proj4j:1.5.0")
    runtimeOnly("org.locationtech.proj4j:proj4j-epsg:1.5.0")
    implementation("net.sf.geographiclib:GeographicLib-Java:2.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
