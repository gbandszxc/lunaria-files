import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.net.URI
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

@CacheableTask
abstract class PrepareMiSansResources : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val localFonts: ConfigurableFileCollection

    @get:Input
    abstract val fontDigests: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val local = localFonts.files.associateBy(File::getName)
        val archive = if (local.isEmpty()) {
            val zip = temporaryDir.resolve("MiSans.zip")
            URI("https://hyperos.mi.com/font-download/MiSans.zip").toURL().openConnection().apply {
                connectTimeout = 15_000
                readTimeout = 60_000
            }.getInputStream().use { input ->
                zip.outputStream().use { output -> input.copyTo(output) }
            }
            ZipFile(zip)
        } else {
            null
        }
        archive.use {
            val output = outputDirectory.get().asFile.resolve("font").apply { mkdirs() }
            for ((weight, expected) in fontDigests.get()) {
                val name = "MiSans-$weight.otf"
                val bytes = local[name]?.readBytes() ?: checkNotNull(archive).let { zip ->
                    val entry = checkNotNull(zip.getEntry("MiSans/otf/$name")) { "MiSans 压缩包缺少 $name" }
                    zip.getInputStream(entry).use { it.readBytes() }
                }
                val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                check(digest == expected) { "$name 的 SHA-256 与 MiSans 4.009 不符" }
                output.resolve("misans_${weight.lowercase()}.otf").writeBytes(bytes)
            }
        }
    }
}

@CacheableTask
abstract class ExtractLibmpvCppRuntime : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val aarFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun extract() {
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        val aar = aarFiles.files.singleOrNull() ?: error("未找到 libmpv AAR 文件")
        ZipFile(aar).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory || !entry.name.startsWith("jni/") || !entry.name.endsWith("/libc++_shared.so")) continue
                val target = output.resolve(entry.name.removePrefix("jni/"))
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { out -> input.copyTo(out) }
                }
            }
        }
    }
}

val libmpvAar: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

val extractLibmpvCppRuntime by tasks.registering(ExtractLibmpvCppRuntime::class) {
    aarFiles.from(libmpvAar)
    outputDirectory.set(layout.buildDirectory.dir("generated/mpv-cxx/jniLibs"))
}

val miSansDigests = mapOf(
    "Regular" to "8e9caa6f34f27c6baad1ecf0058cc13e1801efff698bc23e6e0b095d9a9ed9cb",
    "Semibold" to "8a194c3e7f6813f73a2c68988bf77483296268416fb0c1d0870338a0b23b8c9a",
    "Bold" to "575d0481f579785fab27754a337ad77118a17ba3353210ed84c8af4e96e86247",
)
val prepareMiSansResources by tasks.registering(PrepareMiSansResources::class) {
    fontDigests.set(miSansDigests)
    providers.gradleProperty("miSansDirectory").orNull?.let { directory ->
        localFonts.from(miSansDigests.keys.map { rootProject.file("$directory/otf/MiSans-$it.otf") })
    }
    outputDirectory.set(layout.buildDirectory.dir("generated/misans/res"))
}

val keystorePropertiesFile = rootProject.file("key.properties")
val keystoreProperties = Properties()
val appVersionName = providers.gradleProperty("appVersionName").get()
val appVersionCode = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull() ?: 4
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

android {
    namespace = "com.github.gbandszxc.lunariafiles"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    defaultConfig {
        applicationId = "com.github.gbandszxc.lunariafiles"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
                targets += "lunaria_image"
            }
        }
        buildConfigField("String", "DANMAKU_API_BASE_URL", "\"https://dandan.gbandszxc.cn/api/lunaria/danmaku\"")
    }

    signingConfigs {
        create("release") {
            keyAlias = keystoreProperties["keyAlias"] as String?
            keyPassword = keystoreProperties["keyPassword"] as String?
            storeFile = (keystoreProperties["storeFile"] as String?)?.let { file(it) }
            storePassword = keystoreProperties["storePassword"] as String?
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // libmpv 与 ass-kt 均携带 libc++_shared.so，优先保留 libmpv 附带的较新 NDK C++ 运行库。
        jniLibs.pickFirsts += "**/libc++_shared.so"
    }

    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(prepareMiSansResources, PrepareMiSansResources::outputDirectory)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(extractLibmpvCppRuntime, ExtractLibmpvCppRuntime::outputDirectory)
        variant.outputs.forEach { output ->
            val architecture = output.filters
                .firstOrNull { it.filterType.name == "ABI" }
                ?.identifier
                ?: "universal"
            if (variant.buildType == "release" && architecture != "arm64-v8a" && architecture != "universal") {
                output.enabled.set(false)
            }
            output.outputFileName.set("lunaria-files-${variant.name}-$appVersionName-$architecture.apk")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation(platform("org.jetbrains.kotlinx:kotlinx-serialization-bom:1.8.1"))
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    val media3Version = "1.9.3"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("dev.jdtech.mpv:libmpv:1.1.0")
    libmpvAar("dev.jdtech.mpv:libmpv:1.1.0@aar")
    implementation("io.github.peerless2012:ass-media:0.5.1")
    implementation("io.github.peerless2012:ass-kt:0.5.1")
    implementation("androidx.lifecycle:lifecycle-livedata-core:2.10.0")
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")
    implementation("io.coil-kt.coil3:coil-gif:3.4.0")
    implementation("io.coil-kt.coil3:coil-svg:3.4.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("com.github.penfeizhou.android.animation:apng:3.0.5")
    implementation("com.github.penfeizhou.android.animation:awebp:3.0.5")
    implementation("org.aomedia.avif.android:avif:1.3.0.841110fd")
    // TIFF、容器方向探测及设备不支持的照片编码回退。
    implementation("io.github.yuroyami:imagekodec-heic:0.4.0") { exclude(group = "org.jetbrains.kotlin") }
    implementation("com.hierynomus:smbj:0.14.0")
    implementation("com.rapid7.client:dcerpc:0.12.13")
    implementation("net.lingala.zip4j:zip4j:2.11.6")
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")
    testImplementation(kotlin("test-junit"))
    androidTestImplementation("androidx.room:room-testing:2.8.3")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
