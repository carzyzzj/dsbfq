plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cyj265.iptvplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cyj265.iptvplayer"
        minSdk = 23
        targetSdk = 34
        // 与 CI 构建号同源：本地构建回退 74，CI 构建直接用 run_number。
        // 同一版本号下每次构建各有独立 versionCode，系统安装器不会因「版本未变」
        // 拒绝覆盖；BUILD_NUMBER 取同一个值，两处不会出现两套版本号。
        versionCode = System.getenv("RUN_NUMBER")?.toIntOrNull() ?: 1039
        versionName = "1.19.8"

        // 仅打包目标 ABI：arm64/armv7 覆盖电视盒子与手机，x86_64 供模拟器测试；
        // 去掉 32 位 x86 以减小 APK（FFmpeg 原生库体积较大）。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        // 电视版 / 手机版共用一个代码库，靠 flavor 区分包名、应用名与屏幕方向
        manifestPlaceholders["appOrientation"] = "landscape"

        // 构建号：GitHub Actions 传入 RUN_NUMBER，本地构建默认 0
        buildConfigField("int", "BUILD_NUMBER", (System.getenv("RUN_NUMBER") ?: "0").toString())

        // Bugly AppID 不硬编码到源码：避免 fork 复用作者 Bugly 账户、污染崩溃数据。
        // 优先级：local.properties > 环境变量 BUGLY_APP_ID > 空（空则不上报）。
        // 注意：不能用 java.util.Properties —— Gradle Kotlin DSL 里 java 被解析为
        // JavaPluginExtension 导致 Unresolved reference，故手动解析键值对。
        val buglyAppId = run {
            val f = rootProject.file("local.properties")
            val fromFile = if (f.exists()) {
                f.readLines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
                    .map { it.split("=", limit = 2) }
                    .firstOrNull { it[0].trim() == "BUGLY_APP_ID" }
                    ?.get(1)?.trim()
            } else null
            // 两级都要求非空：避免某一侧存在但值为空时把另一侧覆盖掉
            val fromEnv = System.getenv("BUGLY_APP_ID")?.trim()
            fromFile?.takeIf { it.isNotEmpty() } ?: fromEnv?.takeIf { it.isNotEmpty() } ?: ""
        }
        // 只打印长度与来源，不打印 App ID 本身；CI 日志里一眼能看出 secret 有没有生效
        println(
            "[bugly] BUGLY_APP_ID " + if (buglyAppId.isEmpty()) {
                "未注入（本次构建不会启用崩溃上报）"
            } else {
                "已注入，长度=${buglyAppId.length}"
            }
        )
        buildConfigField("String", "BUGLY_APP_ID", "\"$buglyAppId\"")
    }

    signingConfigs {
        create("release") {
            // CI 构建时通过环境变量注入：SIGNING_STORE_FILE / SIGNING_STORE_PASSWORD /
            // SIGNING_KEY_ALIAS / SIGNING_KEY_PASSWORD。PKCS#12 格式（.p12）。
            val storeFileProp = System.getenv("SIGNING_STORE_FILE") ?: ""
            println("[signing] SIGNING_STORE_FILE=$storeFileProp")
            if (storeFileProp.isNotEmpty() && file(storeFileProp).exists()) {
                storeFile = file(storeFileProp)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: ""
                storeType = "PKCS12"
                println("[signing] release keystore configured: ${file(storeFileProp).absolutePath}")
            } else {
                println("[signing] WARNING: release keystore not found, signing will fail")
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
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // ---------- 电视版 / 手机版 ----------
    // tv  ：包名不变，遥控器焦点 + 横屏，装盒子
    // mobile：包名加 .mobile，可与电视版同机共存，触屏 + 传感器方向
    flavorDimensions += "platform"
    productFlavors {
        create("tv") {
            dimension = "platform"
            resValue("string", "app_name", "栖木IPTV")
            buildConfigField("boolean", "IS_MOBILE", "false")
            manifestPlaceholders["appOrientation"] = "landscape"
        }
        create("mobile") {
            dimension = "platform"
            applicationIdSuffix = ".mobile"
            versionNameSuffix = "-mobile"
            resValue("string", "app_name", "栖木IPTV 手机版")
            buildConfigField("boolean", "IS_MOBILE", "true")
            // 手机版同样固定横屏（和电视版一致，只是操作方式换成触屏手势）
            manifestPlaceholders["appOrientation"] = "landscape"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    // 新增 FFmpeg 扩展后，其传递依赖（kotlin-stdlib / error_prone_annotations 等）
    // 携带重复的 OSGI/META-INF 元数据，Android 打包时去重；这些文件运行时不需要。
    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
    }

}

dependencies {
    // core-ktx 保持 1.16.0：minCompileSdk=35，与当前 AGP 8.7.3 支持上限一致。
    // 1.17+ 要求 minCompileSdk=36 → 触发 AGP 需 8.9.1+ 的校验失败；1.19+ 更是要 37。
    // 要升到 1.17+ 必须先成套升级 AGP 9.x + Gradle 9.x，留到构建链专项升级时再上。
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    // lifecycle 保持 2.8.4：2.11.0 的 lint 检测器（NonNullableMutableLiveDataDetector）
    // 依赖新版 Kotlin 分析 API，与 AGP 8.7.3 内置 lint 运行时不兼容，
    // 会在 lintVitalAnalyzeRelease 抛 IncompatibleClassChangeError 导致构建失败。
    // 本应用未使用 LiveData，待 AGP 升级到 8.13+ 后再一并提升。
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")

    // Media3 (ExoPlayer) 播放内核
    // 1.11.1（1.11.0 的补丁版）：用于 HLS/H.265 时间戳容错修复。
    // 历史：1.4.1 曾长期固定（影视仓同代内核，T1 兼容性最好）；
    // 1.8.0 曾出现 HEVC 硬解 DECODER_INIT_FAILED，故回退 1.4.1。
    // 本次升级目标：解决甘肃移动 IPTV H.265 HLS 流 SampleQueue.commitSample
    // 时间戳非单调递增导致的播放失败（4K/极清频道）。
    // 注：v1.5.0 曾尝试 libVLC 3.5.1 内核（83MB），T1 实测仅 1080P 正常、
    // 4K 花屏/720P 黑屏，且体积过大，已回退纯 EXO 方案。
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    // FFmpeg 软件音频解码（NextLib 预编译 AAR，与 media3 1.11.1 匹配）：
    // 覆盖国内 IPTV TS 常见的 MP2（ExoPlayer 以 audio/mpeg 上报）以及 AC3/E-AC3/AAC/Opus 等。
    // 音频渲染器中 FFmpeg 置于系统 MediaCodec 之前优先选用；FFmpeg 不支持的格式自动回退系统。
    // 直接以本地 AAR 引入（app/libs），避免 CI 从 Maven Central 拉取大构件时被 429 限流。
    implementation(fileTree("libs") { include("*.aar") })
    // 本地 AAR 不传递 POM 依赖，显式补上其注解依赖（编译期需要）
    implementation("com.google.errorprone:error_prone_annotations:2.51.0")

    // 扫码局域网管理：轻量 HTTP 服务 + 二维码编码（体积小，无额外权限）
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.4")

    // Bugly 崩溃自动上报（崩溃自动上传到 bugly.qq.com，无需用户手动导出日志）
    // AppID 在 App.kt 中配置，为空则不上报
    implementation("com.tencent.bugly:crashreport:4.1.9.7")

    // 频道台标加载：Coil 2.7.0（2.x 最终稳定版，minSdk 21 适配老盒子）。
    // 自带内存/磁盘缓存、请求跟随 View 生命周期取消，避免 RecyclerView 滚动错位。
    implementation("io.coil-kt:coil:2.7.0")
}
