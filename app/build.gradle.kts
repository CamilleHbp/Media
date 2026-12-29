import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.xilinjia.krdb")
    id("kotlin-parcelize")
    kotlin("plugin.serialization")
}

composeCompiler {
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
//    stabilityConfigurationFile = rootProject.layout.projectDirectory.file("stability_config.conf")
}

kotlin { jvmToolchain(21) }

val metaInfExcludes = listOf("DEPENDENCIES", "LICENSE", "NOTICE", "CHANGES", "README.md", "NOTICE.txt", "LICENSE.txt", "MANIFEST.MF").map { "/META-INF/$it" }

// Keep release credentials outside the checkout; command-line properties still take precedence.
val releaseSigningProperties = Properties().apply {
    providers.gradleProperty("releaseSigningPropertiesFile").orNull?.let { path ->
        rootProject.file(path).inputStream().use { load(it) }
    }
}

fun androidVersionCode(version: String): Int {
    val parts = version.split('.')
    require(parts.size == 3 && parts.all { it.matches(Regex("0|[1-9][0-9]*")) }) {
        "Expected a numeric major.minor.patch version, got $version"
    }
    val (major, minor, patch) = parts.map { it.toInt() }
    require(minor in 0..999 && patch in 0..999) { "Minor and patch must fit three digits" }
    val code = major * 1_000_000L + minor * 1_000L + patch
    require(code in 1L..2_100_000_000L) { "Invalid Android version code for $version" }
    return code.toInt()
}

configure<ApplicationExtension> {
    namespace = "ac.mdiq.podcini"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        resValue("string", "camille_update_app_id", "podcini")
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 37

        versionName = "12.12.123"
        versionCode = androidVersionCode(requireNotNull(versionName))

        ndkVersion = "29.0.14206865"

        applicationId = "studio.camille.podcini"

        val apiKey = project.findProperty("podcastindexApiKey") as? String ?: ""
        val apiSecret = project.findProperty("podcastindexApiSecret") as? String ?: ""
        if (apiKey.isNotEmpty()) {
            buildConfigField("String", "PODCASTINDEX_API_KEY", "\"$apiKey\"")
            buildConfigField("String", "PODCASTINDEX_API_SECRET", "\"$apiSecret\"")
        } else {
            buildConfigField("String", "PODCASTINDEX_API_KEY", "\"QT2RYHSUZ3UC9GDJ5MFY\"")
            buildConfigField("String", "PODCASTINDEX_API_SECRET", "\"Zw2NL74ht5aCtx5zFL$#MY$##qdVCX7x37jq95Sz\"")
        }
    }

//       sourceSets {
//           getByName("main") {
//               kotlin.directories.add("../../PodciniLib/src/main/kotlin")
//               aidl.directories.add("../../PodciniLib/src/main/aidl")
//           }
//       }

    packaging {
        // Compress native libraries for direct APK downloads, including universal builds.
        jniLibs.useLegacyPackaging = true
        resources {
            excludes.addAll(metaInfExcludes)
            pickFirsts.add("/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
        compose = true
        aidl = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }

    flavorDimensions += "market"
    productFlavors {
        create("free") {
            resValue("string", "camille_update_edition", "free")
            dimension = "market"
        }
        create("play") {
            resValue("string", "camille_update_edition", "play")
            dimension = "market"
        }
    }

    val strictLint = project.hasProperty("strictLint")
    lint {
        checkReleaseBuilds = strictLint
        checkDependencies = strictLint

        warningsAsErrors = strictLint
        abortOnError = strictLint

        disable += listOf(
            "UnsafeOptInUsageError",
            "TypographyDashes",
            "TypographyQuotes",
            "ObsoleteLintCustomCheck",
            "RestrictedApi"
        )
    }

    signingConfigs {
        create("releaseConfig") {
            enableV1Signing = true
            enableV2Signing = true
            storeFile = file(project.findProperty("releaseStoreFile") as? String ?: releaseSigningProperties.getProperty("releaseStoreFile") ?: "keystore")
            storePassword = project.findProperty("releaseStorePassword") as? String ?: releaseSigningProperties.getProperty("releaseStorePassword") ?: "password"
            keyAlias = project.findProperty("releaseKeyAlias") as? String ?: releaseSigningProperties.getProperty("releaseKeyAlias") ?: "alias"
            keyPassword = project.findProperty("releaseKeyPassword") as? String ?: releaseSigningProperties.getProperty("releaseKeyPassword") ?: "password"
        }
    }

    buildTypes {
        getByName("release") {
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            resValue("string", "app_name", "Sonobulle")
            resValue("string", "provider_authority", "studio.camille.podcini.provider")
//            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs["releaseConfig"]
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".benchmark"
            matchingFallbacks += "release"
            resValue("string", "provider_authority", "studio.camille.podcini.benchmark.provider")
        }
        getByName("debug") {
            resValue("string", "app_name", "Sonobulle Debug")
            applicationIdSuffix = ".debug"
            resValue("string", "provider_authority", "studio.camille.podcini.debug.provider")
        }
    }

    androidResources {
        generateLocaleConfig = true
    }

    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        includeInBundle = false
    }
}

androidComponents {
    val androidExt = extensions.getByType<ApplicationExtension>()
    val appName = "Sonobulle"
    val versionName = androidExt.defaultConfig.versionName ?: "0.0.0"

    onVariants { variant ->
        val variantName = variant.name
        val capitalized = variantName.replaceFirstChar { it.uppercase() }

        val copyTask = tasks.register<Copy>("export${capitalized}Apks") {
            from(variant.artifacts.get(SingleArtifact.APK)) {
                include("**/*.apk")
                rename { filename ->
                    filename
                        .replace(Regex("^app"), appName)
                        .replace(Regex("-(release|debug)"), "")
                        .replace(".apk", "-$versionName.apk")
                }
            }
            into(layout.buildDirectory.dir("exported-apks/$variantName"))
        }
        tasks.matching { it.name == "assemble$capitalized" }.configureEach { finalizedBy(copyTask) }
    }
}


dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("org.yaml:snakeyaml:2.4")
    implementation("com.mocharealm.accompanist:lyrics-core-jvm:0.4.5")
    implementation("androidx.paging:paging-runtime:3.4.2")
    implementation("androidx.paging:paging-compose:3.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.0")
    implementation(files("libs/camille-updater-1.0.7.aar"))
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation-layout")
    implementation("com.github.skydoves:colorpicker-compose:1.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.constraintlayout:constraintlayout-compose:1.1.2")

    implementation("androidx.navigation3:navigation3-runtime:1.1.7")
    implementation("androidx.navigation3:navigation3-ui:1.1.7")

    implementation("androidx.lifecycle:lifecycle-viewmodel-navigation3:2.11.0")

    implementation("androidx.annotation:annotation:1.10.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.webkit:webkit:1.17.0")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")

    implementation("androidx.car.app:app:1.7.0")

    implementation("androidx.glance:glance-appwidget:1.2.0")

    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-ui-compose:1.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-datasource-cronet:1.11.1") {
        exclude(group = "com.google.android.gms", module = "play-services-cronet")
    }

    implementation("org.chromium.net:cronet-embedded:500.0.2")

    implementation("com.google.android.material:material:1.14.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlin:kotlin-reflect:${project.property("kotlin_version")}")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
    implementation("org.jetbrains.kotlinx:atomicfu:0.33.0")
    implementation("org.jetbrains.kotlinx:kotlinx-io-core:0.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    implementation("com.github.XilinJia:PodciniLib:1.1.4")
    implementation("io.github.xilinjia.krdb:library-base:${project.property("krdb_version")}")

    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-ktor3:3.6.3")

    implementation("io.ktor:ktor-http:3.6.0")
    implementation("io.ktor:ktor-client-core:3.6.0")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")
    implementation("io.ktor:ktor-utils:3.6.0")

    implementation("com.fleeksoft.ksoup:ksoup:0.2.6")
    implementation("com.fleeksoft.ksoup:ksoup-network:0.2.6")

    implementation("io.github.pdvrieze.xmlutil:core:1.0.2.1")
    implementation("io.github.pdvrieze.xmlutil:serialization:1.0.2.1")
    implementation("io.github.pdvrieze.xmlutil:core-android:1.0.2.1")

    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("com.squareup.okio:okio:3.18.2")

    implementation("net.dankito.readability4j:readability4j:1.0.8")

    "freeImplementation"("org.conscrypt:conscrypt-android:2.7.0")

    "playImplementation"("androidx.media3:media3-cast:1.11.0")
    "playImplementation"("androidx.mediarouter:mediarouter:1.8.1")
    "playImplementation"("com.google.android.gms:play-services-base:18.10.1")
    "playImplementation"("com.google.android.gms:play-services-cast-framework:22.3.1")
}

 val copyLicenseTask = tasks.register<Copy>("copyLicense") {
     from("../LICENSE")
     into("src/main/assets/")
     rename { "$it.txt" }
 }

 val copyTagLicenses = tasks.register<Copy>("copyTagLicenses") {
     from("../third_party/whisper.cpp/LICENSE") { rename { "whisper-license.txt" } }
     from("../third_party/taglib-2.3.2/COPYING.MPL") { rename { "taglib-MPL.txt" } }
     from("../third_party/taglib-2.3.2/3rdparty/utfcpp/LICENSE") { rename { "utf8cpp-license.txt" } }
     into("src/main/assets/")
 }


 tasks.named("preBuild") {
     dependsOn(copyLicenseTask)
     dependsOn(copyTagLicenses)
 }
