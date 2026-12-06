plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val legalAssets = layout.buildDirectory.dir("generated/legalAssets")
val bundleLegalDocuments by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory) {
        include("TERMS_OF_USE.md", "PRIVACY.md", "DISCLAIMER.md")
    }
    into(legalAssets.map { it.dir("legal") })
}

android {
    namespace = "it.catastoitalia.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "it.catastoitalia.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.2.2-alpha01"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets["main"].assets.srcDir(legalAssets)

    packaging.resources.excludes += setOf(
        "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt",
        "META-INF/NOTICE.md", "META-INF/DEPENDENCIES",
    )

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.named("preBuild") { dependsOn(bundleLegalDocuments) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":packages"))
    implementation(project(":cadastre"))
    implementation(project(":map"))
    implementation(project(":survey"))
    implementation(project(":photo"))
    implementation(project(":report"))
    implementation(platform("androidx.compose:compose-bom:2026.01.01"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.01.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("org.maplibre.gl:android-sdk-opengl:13.8.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
