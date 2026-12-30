import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.emberdeck.emu"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.emberdeck.emu"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "1.0.0-beta.15"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O2", "-fvisibility=hidden")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }
    }

    // The release key lives outside the project, so that it can't end up in git. See ./dev release.
    val keyInfo = File(System.getProperty("user.home"), "Emberdeck-Release-Key/key.properties")
    if (keyInfo.exists()) signingConfigs.create("release") {
        val info = Properties().apply { keyInfo.inputStream().use { load(it) } }
        storeFile = File(keyInfo.parentFile, info.getProperty("file"))
        storePassword = info.getProperty("password")
        keyAlias = info.getProperty("alias")
        keyPassword = info.getProperty("password")
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true // Google Play asks for it, see proguard-rules.pro
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
            externalNativeBuild { cmake { cppFlags += "-DEMBERDECK_BENCH" } }
        }
    }

    // full: all cores, may download and import others.
    // play: only what is built in, as Google Play asks. No box art or homebrew downloads, no 3DS and no Wii (GameCube stays).
    // github: like play, but with 3DS, Wii, box art and homebrew downloads.
    // Neither of the two has Snes9x and Gambatte (see the end of this file).
    // Each of the three has its own ID, so they fit on one phone.
    flavorDimensions += "store"
    productFlavors {
        create("full") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "HAS_3DS_AND_WII", "true")
            buildConfigField("boolean", "DOWNLOADS_BOX_ART", "true")
            buildConfigField("boolean", "HAS_HOMEBREW", "true")
            buildConfigField("boolean", "HAS_EXTRA_SKINS", "true")
            buildConfigField("boolean", "LOOKS_FOR_UPDATES", "false")
        }
        create("play") {
            dimension = "store"
            applicationId = "com.emberdeck.app" // can never change once it is on Google Play
            buildConfigField("boolean", "HAS_3DS_AND_WII", "false")
            buildConfigField("boolean", "DOWNLOADS_BOX_ART", "false")
            buildConfigField("boolean", "HAS_HOMEBREW", "false")
            buildConfigField("boolean", "LOOKS_FOR_UPDATES", "false") // Google Play does that, and doesn't allow another way
            buildConfigField("boolean", "HAS_EXTRA_SKINS", "false")
        }
        create("github") {
            dimension = "store"
            applicationId = "com.emberdeck.git"
            buildConfigField("boolean", "LOOKS_FOR_UPDATES", "true")
            buildConfigField("boolean", "HAS_3DS_AND_WII", "true")
            buildConfigField("boolean", "DOWNLOADS_BOX_ART", "true")
            buildConfigField("boolean", "HAS_HOMEBREW", "true")
            buildConfigField("boolean", "HAS_EXTRA_SKINS", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    // Cores built by cores/build.sh. Any that are missing can be downloaded in the full version instead.
    sourceSets["main"].jniLibs.srcDir("../cores/out")
    // docs also holds the website: only the privacy policy belongs in the app
    androidResources.ignoreAssetsPatterns += listOf("!index.html", "!web", "!CNAME")
    sourceSets["github"].java.srcDir("src/play/java")
    sourceSets["github"].res.srcDir("src/play/res")
    sourceSets["main"].assets.srcDirs("../cores/assets", "../docs") // docs: the privacy policy, also on the website

    packaging {
        jniLibs {
            // Cores are opened by path, so they have to be unpacked at install
            useLegacyPackaging = true
        }
    }
}

// Snes9x forbids commercial use and Gambatte is GPL v2 only, which don't go with the GPL v3 of other
// parts. bsnes, SameBoy and mGBA play the same games.
androidComponents {
    for (store in listOf("play", "github")) onVariants(selector().withFlavor("store" to store)) {
        it.packaging.jniLibs.excludes.addAll("**/libsnes9x_*.so", "**/libgambatte_*.so")
        if (store == "play") it.packaging.jniLibs.excludes.add("**/libazahar_*.so")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.tukaani:xz:1.10") // many xdelta patches are packed with it

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own only works on a phone
}
