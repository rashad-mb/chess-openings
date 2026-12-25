import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/** The repository root. The engine, the opening names and the pieces are shared with the iPhone app. */
val shared = rootDir.parentFile

android {
    namespace = "com.rashadmb.chess"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        // Never change this: Android would treat the app as a different one. It is independent of the app's name.
        applicationId = "com.rashadmb.chess"
        minSdk = 26
        targetSdk = 36
        versionCode = System.getenv("BUILD_NUMBER")?.toInt() ?: 1
        versionName = "1.0.$versionCode"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    // Android only installs an update that is signed with the same key as the installed app, so releases always
    // use the one key, which is kept outside this repository. Without it, a throwaway debug key signs the build.
    val keyFile = System.getenv("KEYSTORE_FILE")
    if (!keyFile.isNullOrEmpty()) {
        signingConfigs.create("release") {
            storeFile = file(keyFile)
            storeType = "pkcs12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "app"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

/** Copies files shared with the iPhone app into the APK, without their folders. [newName] renames a single file, such as "drawable/new.png". */
abstract class CopyShared : DefaultTask() {
    @get:InputFiles abstract val files: ConfigurableFileCollection
    @get:Input @get:Optional abstract val newName: Property<String>
    @get:OutputDirectory abstract val into: DirectoryProperty
    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction fun copy() {
        fs.sync {
            from(files)
            into(into)
            eachFile { path = newName.getOrElse(name) }
            includeEmptyDirs = false
        }
    }
}

val copyAssets = tasks.register<CopyShared>("copyAssets") {
    files.from(File(shared, "Resources/openings.tsv"))
    files.from(fileTree(File(shared, "App/Assets.xcassets")) { include("*.imageset/*.png") })
}
val copyIcon = tasks.register<CopyShared>("copyIcon") {
    files.from(File(shared, "App/Assets.xcassets/AppIcon.appiconset/icon.png"))
    newName = "drawable-nodpi/ic_app.png"
}
androidComponents.onVariants {
    it.sources.assets?.addGeneratedSourceDirectory(copyAssets, CopyShared::into)
    it.sources.res?.addGeneratedSourceDirectory(copyIcon, CopyShared::into)
}

/** Builds the engine for this computer, so that the tests can use it. */
val hostEngine = tasks.register<Exec>("hostEngine") {
    val out = layout.buildDirectory.dir("host-engine").get().asFile
    inputs.dir(File(shared, "Engine"))
    inputs.dir("src/main/cpp")
    outputs.dir(out)
    val jdk = File(System.getProperty("java.home"), "include")
    commandLine(
        "sh", "-c",
        "cmake -S src/main/cpp -B '$out' -DCMAKE_BUILD_TYPE=Release -DJNI_INCLUDE='$jdk' && cmake --build '$out' -j")
}
tasks.withType<Test>().configureEach {
    dependsOn(hostEngine)
    systemProperty("java.library.path", layout.buildDirectory.dir("host-engine").get().asFile.path)
    systemProperty("fixtures", File(shared, "Tests/Fixtures").path)
    systemProperty("screenshots", layout.buildDirectory.dir("screenshots").get().asFile.path)
    systemProperty("robolectric.graphicsMode", "NATIVE")
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    maxHeapSize = "3g"
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2025.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
