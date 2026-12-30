import com.android.build.api.variant.FilterConfiguration
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Task

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val releaseVersionNameProp = providers.gradleProperty("releaseVersionName").orElse("0.0.7")
val releaseVersionCodeProp = providers.gradleProperty("releaseVersionCode")
    .map { it.toIntOrNull() ?: 7 }
    .orElse(7)
val enableAbiSplitsProp = providers.gradleProperty("enableAbiSplits")
    .map { it.toBoolean() }
    .orElse(false)
val allowDebugReleaseSigningProp = providers.gradleProperty("allowDebugReleaseSigning")
    .map { it.toBoolean() }
    .orElse(false)

val isReleaseTaskRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}

val keystorePathValue = providers.environmentVariable("KEYSTORE_PATH").orNull
val keystorePasswordValue = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
val keyAliasValue = providers.environmentVariable("KEY_ALIAS").orNull
val keyPasswordValue = providers.environmentVariable("KEY_PASSWORD").orNull

val keystoreFile = if (!keystorePathValue.isNullOrBlank()) file(keystorePathValue) else null
val hasValidReleaseKeystore = keystoreFile != null &&
    keystoreFile.exists() &&
    keystoreFile.isFile &&
    keystoreFile.length() > 0L &&
    !keystorePasswordValue.isNullOrBlank() &&
    !keyAliasValue.isNullOrBlank() &&
    !keyPasswordValue.isNullOrBlank()

val allowDebugReleaseSigning = allowDebugReleaseSigningProp.get()
val baseVersionCode = releaseVersionCodeProp.get()

android {
    namespace = "com.example.swiftgrab"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.example.swiftgrab"
        minSdk = 26
        targetSdk = 35
        versionCode = baseVersionCode
        versionName = releaseVersionNameProp.get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    splits {
        abi {
            isEnable = enableAbiSplitsProp.get() || isReleaseTaskRequested
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            if (hasValidReleaseKeystore && keystoreFile != null) {
                storeFile = keystoreFile
                storePassword = keystorePasswordValue
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasValidReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

val abiVersionOffsets = mapOf(
    "armeabi-v7a" to 1,
    "arm64-v8a" to 2,
    "x86_64" to 3
)

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { output ->
            val abiFilter = output.filters.find {
                it.filterType == FilterConfiguration.FilterType.ABI
            }
            val offset = abiFilter?.identifier?.let { abiVersionOffsets[it] } ?: 0
            val versionCodeValue = if (hasValidReleaseKeystore) {
                baseVersionCode * 10 + offset
            } else {
                baseVersionCode
            }
            output.versionCode.set(versionCodeValue)
        }
    }
}

private class RequireReleaseSigningAction(
    private val releaseSigningGuarded: Boolean
) : Action<Task> {
    override fun execute(task: Task) {
        if (releaseSigningGuarded) {
            throw GradleException(
                "Release keystore is missing or invalid. Configure KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD, or pass -PallowDebugReleaseSigning=true for local verification."
            )
        }
    }
}

val isReleaseSigningGuarded = !hasValidReleaseKeystore && !allowDebugReleaseSigning
tasks.matching { task ->
    when (task.name) {
        "validateSigningRelease",
        "packageRelease",
        "assembleRelease",
        "bundleRelease" -> true
        else -> false
    }
}.configureEach {
    doFirst(RequireReleaseSigningAction(isReleaseSigningGuarded))
}

dependencies {
    // youtubedl-android, ffmpeg, & aria2c
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    implementation(libs.youtubedl.aria2c)

    // AndroidX & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Jetpack Compose & Material 3
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.coil.compose)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.test.ext.junit.ktx)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
