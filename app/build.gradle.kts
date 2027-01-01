plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

// Given by the release workflow, which counts on from the last tag: scripts/version.sh. The number Android compares follows from it.
// The middle one counts as two more than it is: 0.3.0 and later 0.4.0 were withdrawn after some had installed them, and the 0.2.9 and 0.3.3 that took their places have to go over them.
val appVersion = findProperty("appVersion") as String? ?: "0.0.0-dev"
val appCode = appVersion.substringBefore('-').split('.').map { it.toInt() }.let { (a, b, c) -> require(b < 999 && c < 1000); (a * 1_000_000 + (b + 2) * 1_000 + c) * 10 }
// What a pull request is built into is signed with another key and could not go over a release. So it is an app of its own, to be installed next to it.
val trial = "-dev." in appVersion

android {
    namespace = "dev.typemore.ime"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.typemore.ime"
        minSdk = 29
        targetSdk = 36
        versionCode = maxOf(1, appCode)
        versionName = appVersion
        if (trial) applicationIdSuffix = ".dev"
        manifestPlaceholders["label"] = if (trial) "文乃 测试版" else "@string/app_name"
        ndk { abiFilters += (findProperty("abis") as String? ?: "arm64-v8a").split(",") }
    }
    signingConfigs {
        create("release") {
            // Supply your own with -Pkeystore=... -PkeystorePass=...; otherwise the debug key is used.
            (findProperty("keystore") as String?)?.let { storeFile = file(it); storePassword = findProperty("keystorePass") as String; keyAlias = "typemore"; keyPassword = findProperty("keystorePass") as String }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (findProperty("keystore") != null) "release" else "debug")
        }
    }
    // Compressed already. Stored as they are, the app can map them while it unpacks them.
    androidResources { noCompress += "xz" }
    packaging { resources.excludes += setOf("META-INF/**", "kotlin/**", "**/*.kotlin_*", "DebugProbesKt.bin") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests { isIncludeAndroidResources = true; all {
        it.maxHeapSize = "2g"; it.systemProperty("robolectric.graphicsMode", "NATIVE")
        // Tests drive the real engine: a host build of it, and the real dictionaries, unpacked by the app on the first run.
        // Without the engine among the inputs, results from before it changed are taken out of the cache.
        it.inputs.files(fileTree("$rootDir/native/target/release") { include("libtypemore.*"); exclude("*.d") }).withPropertyName("engine").withPathSensitivity(PathSensitivity.NONE)
        it.jvmArgs("-Djava.library.path=$rootDir/native/target/release"); it.systemProperty("typemore.dict", "$projectDir/build/dict"); it.systemProperty("typemore.shots", (project.findProperty("shots") ?: "") as String)
        (project.findProperty("robolectricDir") as String?)?.let { d -> it.systemProperty("robolectric.offline", "true"); it.systemProperty("robolectric.dependency.dir", d) }
        it.maxParallelForks = maxOf(2, Runtime.getRuntime().availableProcessors() - 1); it.testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = true }
    } } }
    lint { checkReleaseBuilds = false }
}
// The dictionaries are too big for the repository. They come from a release of the engine.
val dict = tasks.register<Exec>("dict") { inputs.file("dict.lock"); outputs.dir("src/main/assets/dict"); commandLine("$rootDir/scripts/dict.sh") }
tasks.named("preBuild") { dependsOn(dict) }

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); freeCompilerArgs.addAll("-Xno-param-assertions", "-Xno-call-assertions", "-Xno-receiver-assertions") } }
dependencies {
    // Lets ART compile the keyboard ahead of time even when the APK was not installed by a store.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    testImplementation("junit:junit:4.13.2")
    // Reads the style the keyboard writes for password managers.
    testImplementation("androidx.autofill:autofill:1.3.0")
    testImplementation("org.robolectric:robolectric:4.15.1")
}
