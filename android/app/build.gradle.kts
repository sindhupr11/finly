plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }

android {
    namespace = "dev.finnly.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { applicationId = "dev.finnly.app"; minSdk = 34; targetSdk = 36; versionCode = 15; versionName = "0.10"
        manifestPlaceholders["label"] = "Finly"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // The debug build is a separate app, "Finly test", so trying things out can't touch real data.
    // The release build is signed with this computer's debug key, which is enough for a personal app.
    buildTypes {
        debug { applicationIdSuffix = ".test"; manifestPlaceholders["label"] = "Finly test" }
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
