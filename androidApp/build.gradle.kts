plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.cuisson.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.cuisson.android"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        // -Pcuisson.sold=true makes the build for the shop, which has a Trial.
        buildConfigField(
            "boolean", "SOLD",
            providers.gradleProperty("cuisson.sold").getOrElse("false"),
        )
        // Every phone and the emulator. x86 has not been sold in years and the engine is 20 MB of each.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        // What the tests run as. Android's connected tests uninstall the app they tested when
        // they finish, library and all, so they must never be the app somebody keeps their
        // recipes in. A different application id makes that impossible rather than unlikely.
        create("journey") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".journey"
            matchingFallbacks += "debug"
        }
    }
    testBuildType = "journey"

    // The screens, driven on the JVM with Android's own resources. See src/test.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        animationsDisabled = true
    }
    // One set of journeys, run on the JVM for speed and on an emulator for the truth.
    sourceSets {
        getByName("test").kotlin.directories.add("src/sharedTest/kotlin")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/kotlin")
    }
}

dependencies {
    implementation(project(":shared:domain"))
    implementation(project(":shared:data"))
    implementation(project(":shared:importer"))
    implementation(project(":shared:text"))
    implementation(project(":shared:sync"))
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.coroutines.core)

    // Runs the models that read a printed page. Pinned, because later ones report to Microsoft.
    implementation(libs.onnxruntime.android)

    implementation(libs.androidx.core.ktx)
    implementation("androidx.collection:collection:1.5.0")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    "journeyImplementation"(libs.compose.ui.tooling)
    "journeyImplementation"(libs.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.espresso.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
