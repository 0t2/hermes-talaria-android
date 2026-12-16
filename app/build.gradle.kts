import java.util.Properties
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The release key is read from keystore.properties at the repository root (ignored by git):
// storeFile, storePassword, keyAlias, keyPassword. Without it a release build is left unsigned.
val releaseKey: Properties? = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
    val props = Properties()
    file.inputStream().use<java.io.InputStream, Unit> { props.load(it) }
    props
}

// Include uncommitted changes. Only hash source inputs, never local signing configuration.
val sourceId = MessageDigest.getInstance("SHA-256").apply {
    val inputs = fileTree("src") {
        include("main/**", "debug/**")
        exclude("**/._*", "**/.DS_Store")
    }.files + buildFile + rootProject.file("gradle/libs.versions.toml")
    for (input in inputs.sortedBy { it.relativeTo(projectDir).invariantSeparatorsPath }) {
        update(input.relativeTo(projectDir).invariantSeparatorsPath.toByteArray())
        update(input.readBytes())
    }
}.digest().take(5).joinToString("") { "%02x".format(it) }

android {
    namespace = "me.zerot2.talaria"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "me.zerot2.talaria"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 28
        // Keep API 36 behavior until local Dashboard access and trusted proxies are verified on Android 17.
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
    }

    if (releaseKey != null) {
        signingConfigs.create("release") {
            storeFile = rootProject.file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    // One APK per processor family plus a universal one, for GitHub releases:
    // ./gradlew :app:assembleRelease -PabiSplits. Off otherwise, so debug builds stay a single APK.
    // Google Play gets the app bundle (bundleRelease) and splits it by itself.
    splits {
        abi {
            isEnable = providers.gradleProperty("abiSplits").isPresent
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug.$sourceId"
            applicationIdSuffix = ".debug"
            enableUnitTestCoverage = providers.gradleProperty("coverage").isPresent
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        // Built as the release is, named and signed as the debug app is: it installs over the debug
        // app and keeps its sign-in. For trying the app at the speed it really runs at, which a
        // debuggable build with unoptimised Compose is far from.
        create("fast") {
            initWith(getByName("release"))
            versionNameSuffix = "-fast.$sourceId"
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    // What the debug app's name changes in its resources (its shortcuts) holds for this one too.
    sourceSets {
        getByName("fast") { res.srcDir("src/debug/res") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Tells Android which languages the app speaks, so that it can be given one of its own (Settings, App languages).
    androidResources {
        generateLocaleConfig = true
        // The voice models are mapped straight from the APK, which they can be only when stored.
        noCompress += "tflite"
    }
}

// The open-source licences page (Settings → About) lists what each variant's APK holds: see
// buildSrc/src/main/kotlin/OpenSourceLicenses.kt and app/licenses/.
androidComponents {
    onVariants { variant ->
        val runtime = variant.runtimeConfiguration
        val licences = tasks.register<OpenSourceLicensesTask>("generate${variant.name.replaceFirstChar(Char::uppercase)}OpenSourceLicenses") {
            poms.set(project.pomFacts(runtime))
            val artifacts = runtime.incoming.artifacts.resolvedArtifacts
            artifactIds.set(artifacts.map { all -> all.map { it.id.componentIdentifier.displayName } })
            artifactPaths.set(artifacts.map { all -> all.map { it.file.absolutePath } })
            artifactFiles.from(artifacts.map { all -> all.map { it.file } })
            licenceTexts.set(layout.projectDirectory.dir("licenses"))
            bundled.set(layout.projectDirectory.file("licenses/bundled-components.json"))
            assets.set(layout.projectDirectory.dir("src/main/assets"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(licences, OpenSourceLicensesTask::outputDirectory)
    }
}

dependencies {
    constraints {
        implementation(libs.guava) {
            because("Use the Android deserialization fix for GHSA-xxph-c9ww-hj94")
        }
    }
    implementation(libs.zxing.core)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.adaptive)
    implementation(libs.compose.adaptive.layout)
    implementation(libs.compose.adaptive.navigation)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.markdown.renderer.m3)
    implementation(libs.highlights)
    implementation(libs.zoomable)
    implementation(libs.androidx.webkit)
    implementation(libs.media3.inspector.frame)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.effect)
    implementation(libs.media3.transformer)
    implementation(libs.media3.ui)
    implementation(libs.media3.okhttp)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    // Glance draws its widgets through WorkManager. Named here to give it job numbers of its own: see TalariaApplication.
    implementation(libs.androidx.work.runtime)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.camera.video)
    // The QR scanner of Google Play services: no camera permission, and the app gets only the text. See ui/signin/CodeScanner.kt.
    implementation(libs.play.services.code.scanner)
    // MainActivity uses Compose activity-result launchers from a FragmentActivity.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // Hears when speech starts and stops (Silero VAD) and whether a pause ends the sentence (Smart Turn). See voice/VoiceModels.kt.
    // Only the interpreter is used: not the delivery of models through Google Play that comes with it.
    implementation(libs.litert) {
        exclude(group = "com.google.android.play", module = "ai-delivery")
    }

    // Real-time notifications without Google services: a distributor app the user picks (ntfy, for one) hands
    // over what the Hermes host pushes. See push/Push.kt.
    implementation(libs.unifiedpush.connector)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.kotlinx.coroutines.test)
}
