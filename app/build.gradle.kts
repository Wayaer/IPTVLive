plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.iptv.live"
    // Compose 1.13 起要求 API 37.1+，本机装的是 android-37.2
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.iptv.live"
        // Compose Material3 1.5 起要求 minSdk 24（Android 7.0）
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
        vectorDrawables { useSupportLibrary = true }
    }

    // 渠道：local 是本地局域网版，内置一个默认源；其他渠道不预置任何源
    flavorDimensions += "channel"
    productFlavors {
        create("local") {
            dimension = "channel"
            buildConfigField(
                "String",
                "DEFAULT_SOURCE_URL",
                "\"http://192.168.31.2/iptv.m3u\""
            )
        }
        create("general") {
            dimension = "channel"
            buildConfigField("String", "DEFAULT_SOURCE_URL", "\"\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 电视侧载需要已签名的包，这里复用 debug 证书
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // 按 ABI 分包：32 位（armeabi-v7a，老电视）与 64 位（arm64-v8a，手机）各出一个独立 APK
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            // 不额外产出包含全部架构的通用包
            isUniversalApk = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // TV 焦点导航基于 Compose 原生 focus 系统实现，不引入 tv-material
    // （tv-material 要求 minSdk 23，且焦点行为不如手写可控）

    // Media3 播放内核
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.11.1")
    implementation("androidx.media3:media3-datasource-rtmp:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")

    // MP2（MPEG-1 Layer II）软解：Android 普遍没有 audio/mpeg-L2 解码器，
    // 而国内 IPTV 大量频道用 MP2 音频，只能自己解（纯 Java，解码层不依赖 javax.sound）
    implementation("com.googlecode.soundlibs:jlayer:1.0.1.4")

    // 直播源持久化（DataStore）
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // 网络拉取直播源
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 扫码添加：电视上生成二维码，手机扫码进局域网网页填地址
    implementation("com.google.zxing:core:3.5.3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
