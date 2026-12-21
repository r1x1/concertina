import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.android.compose.screenshot") version "0.0.1-alpha16" apply false
}
// SOURCE_DATE_EPOCH allows rebuilding an older release with its original UTC date.
val buildInstant=providers.environmentVariable("SOURCE_DATE_EPOCH").orNull?.let {Instant.ofEpochSecond(it.toLong())} ?: Instant.now()
val dateVersion=DateTimeFormatter.ofPattern("yyyy.MM.dd").withZone(ZoneOffset.UTC).format(buildInstant)
fun gitOutput(vararg args: String): String = runCatching {
    providers.exec {
        workingDir(rootProject.projectDir)
        commandLine("git",*args)
        isIgnoreExitValue=true
    }.standardOutput.asText.get().trim()
}.getOrDefault("")
val revision=gitOutput("rev-parse","--short=10","HEAD").takeIf {it.matches(Regex("[0-9a-f]{7,40}"))} ?: "unknown"
val modified=gitOutput("status","--porcelain","--untracked-files=no").isNotBlank()

android {
    namespace = "io.github.r1x1.concertina"
    ndkVersion = "30.0.16248370"
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = "io.github.r1x1.concertina"
        minSdk = 28
        targetSdk = 37
        versionCode = 12
        versionName = dateVersion
        buildConfigField("String","GIT_REVISION","\"$revision\"")
        buildConfigField("boolean","LOCAL_CHANGES",modified.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = false } }
    buildTypes {
        getByName("debug") {
            // A disposable package for on-device rendering tests; never touches the installed app's settings.
            applicationIdSuffix = if(providers.gradleProperty("renderBench").orNull=="true") ".renderbench" else ".debug"
        }
        release {
            versionNameSuffix = "-development"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("stable") {
            initWith(getByName("release"))
            versionNameSuffix = "-stable"
            matchingFallbacks += "release"
        }
        create("optimized") {
            initWith(getByName("release"))
            versionNameSuffix = null
            applicationIdSuffix = ".benchmark"
            signingConfig=signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        create("profile") {
            initWith(getByName("optimized"))
            isMinifyEnabled=false
            isShrinkResources=false
        }
    }
    for (variant in listOf("optimized", "profile")) {
        sourceSets.getByName(variant).setRoot("src/benchmarkTarget")
    }
}
androidComponents.onVariants { variant ->
    if (variant.buildType == "release" || variant.buildType == "stable") {
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.exifinterface:exifinterface:1.3.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.3")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.33.0")
    implementation("org.commonmark:commonmark-ext-task-list-items:0.33.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.08.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20260719")
}
val buildRust by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("uv", "run", "--no-project", "--python", ">=3.12", "--", "python", "../core/scripts/build_native.py")
    inputs.files(rootProject.fileTree("../core") { exclude("**/target/**", "**/.build/**") })
    inputs.files(rootProject.fileTree("../network") { include("*.go", "go.mod", "go.sum") })
    outputs.dir(project.file("src/main/jniLibs/arm64-v8a"))
}
tasks.named("preBuild").configure { dependsOn(buildRust) }

// Keep host-side preview tooling out of normal Android builds.
val screenshotFlag = "android.experimental.enableScreenshotTest"
if (providers.gradleProperty(screenshotFlag).orNull == "true") {
    apply(plugin = "com.android.compose.screenshot")
    android.experimentalProperties[screenshotFlag] = true
    dependencies {
        "screenshotTestImplementation"("com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha16")
        "screenshotTestImplementation"("androidx.compose.ui:ui-tooling")
    }
    androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) {
        tasks.named<com.android.compose.screenshot.tasks.PreviewScreenshotUpdateTask>("updateDebugScreenshotTest") {
            testEngineInput.referenceImageDir.set(layout.buildDirectory.dir("preview-references"))
            testEngineInput.previewImageOutputDir.set(layout.buildDirectory.dir("previews"))
        }
    }
}
