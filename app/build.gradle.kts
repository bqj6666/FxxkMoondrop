plugins {
    id("com.android.application")
    // 3.2.13: AGP 9.0 起 Kotlin 支持由 AGP 内置，
    // 不能再声明 org.jetbrains.kotlin.android（会直接报错，见 kotl.in/gradle/agp-built-in-kotlin）
}

android {
    namespace = "com.fxxkmoondrop.secret"
    // material-color-utilities 5.0.1 要求 compileSdk >= 37；targetSdk 保持 37（用户一直使用 37）。
    compileSdk = 37

    defaultConfig {
        applicationId = "com.fxxkmoondrop.secret"
        minSdk = 32
        targetSdk = 37
        versionCode = 470
        versionName = "3.7.0"

        // DexKit 自带 4 个 ABI 的 libdexkit.so；x86/x86_64 只服务模拟器，
        // 剔除后单 APK 省约 0.8MB（模块只跑在真机上）。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("app2.keystore")
            storePassword = providers.environmentVariable("FXXK_KEYPASS").orElse(providers.gradleProperty("fxxkKeypass")).getOrElse("")
            keyAlias = providers.gradleProperty("fxxkKeyAlias").getOrElse("fxxk")
            keyPassword = providers.environmentVariable("FXXK_KEYPASS").orElse(providers.gradleProperty("fxxkKeypass")).getOrElse("")
        }
    }

    buildTypes {
        release {
            // 3.2.13: 开启 R8 压缩与资源裁剪，减小发布 APK 体积。
            //
            // 风险已逐项核实（全仓 91 处反射）：
            //   - 反射目标全是外部类（android.* / com.android.* / com.google.android.material.*
            //     / com.moondroplab.* / com.qualcomm.*），不在我们 APK 内，不受影响；
            //   - 真正的风险只有「LSPosed 按字符串加载入口」与「manifest 声明的组件
            //     被系统按字符串实例化」两类，已在 proguard-rules.pro 里按需 keep。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // 源码复用现有 src/（单一权威源，不复制双份）
    sourceSets {
        getByName("main") {
            // 3.2.13: srcDirs() 在 AGP 9 已废弃，改用 directories 可变集合。
            //
            // ⚠️ 必须**同时**注册 kotlin 与 java：原来的 java.srcDirs("../src")
            // 会同时把该目录纳入 Kotlin 与 Java 两套源；只写 java.directories 时
            // compileDebugKotlin 会报 NO-SOURCE，随后 Java 侧因找不到 Kotlin
            // 生成的类（如 AppLog.hex）报「cannot find symbol」——症状离根因很远。
            // 本项目源码在仓库根 src/（不是 app/src/），这个布局不能改。
            kotlin.directories.add("../src")
            java.directories.add("../src")
            manifest.srcFile("src/main/AndroidManifest.xml")
        }
    }

    compileOptions {
        // 3.2.13: 17 -> 21，与 CI 的 JDK 21 及上方 jvmTarget 保持一致。
        // 三处（compileOptions / jvmTarget / CI java-version）必须同步改，
        // 否则会出现「Kotlin 字节码 21 + Java 目标 17」的混编警告或失败。
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    // Kotlin 2.3+ 起 kotlinOptions.jvmTarget 由警告升级为错误，须用 compilerOptions DSL。
    // 位置必须在顶层 kotlin {}（不能放在 android {} 内），见 kotl.in/u1r8ln

    // 纯 JVM 单元测试（GaiaCommands 帧构造/映射）；无 Android 依赖，缺失的框架桩返回默认值
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        aidl = true
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
                "META-INF/versions/**"
            )
        }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.9.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // 蓝牙详情页「耳机控制」：自己当 SliceProvider，交给系统官方 SliceView 渲染
    implementation("androidx.slice:slice-core:1.0.0")
    implementation("androidx.slice:slice-builders:1.0.0")
    implementation("androidx.core:core:1.16.0")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
    implementation("androidx.fragment:fragment:1.7.1")
    implementation("androidx.lifecycle:lifecycle-runtime:2.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.transition:transition:1.5.1")
    implementation("androidx.vectordrawable:vectordrawable:1.2.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.10")

    // Xposed API：仅编译期（运行时由 LSPosed 提供）
    compileOnly("io.github.libxposed:api:102.0.0")

    // DexKit（org.luckypray:dexkit）：运行时解析目标 APK 的 dex，
    // 用特征（字符串/调用关系/修饰符）反查被混淆的类与方法，
    // 避免把混淆名硬编码进来。
    // 文档：https://luckypray.org/DexKit/
    implementation("org.luckypray:dexkit:2.3.0")

    // Material 3 Expressive 2025 动态配色 HCT / ColorSpec 计算（纯 JVM/Android）
    implementation("com.materialkolor:material-color-utilities:5.0.1")

    testImplementation("junit:junit:4.13.2")
    // 测试专用：android.jar 里的 org.json 是桩（且 unitTests.isReturnDefaultValues=true
    // 会让它静默返回默认值），必须用真实实现才能验证 release 响应的解析。
    // 仅测试期生效，不进 APK、不增加运行时体积。
    testImplementation("org.json:json:20260719")
    // 3.0.3: HookGuardTest 需要 XposedInterface.Chain 做桩，测试期才把它放进 classpath
    // （主代码仍是 compileOnly，运行时由 LSPosed 提供，不进 APK）
    testImplementation("io.github.libxposed:api:102.0.0")
}

// 3.2.13: 删除 postEdf（EDF 作用域注入 + 重签）整段。
//
// 查证结论：这个任务**从未被执行过**，而且执行了也没意义。
//   - 它注册于 768d9db，但同一次提交里 `tasks.configureEach` 只留了空壳
//     （`if (name == "assembleRelease") { }`），没有任何 dependsOn/ finalizedBy，
//     所以 postEdf 一直是「注册了但没人调用」的死代码。
//   - 它唯一比 packaging 多做的事是注入 `ascope.list`，而该文件
//     `git log --all` 查不到任何记录 —— 从未存在过，post_edf.py 会直接 skip。
//   - `scope.list` 早由 packaging.resources.merges = "META-INF/xposed/*"
//     自动合入 APK（已下载 ci-209 产物核实：META-INF/xposed/ 下
//     java_init.list / module.prop / scope.list 三者俱全）。
//
// 即：功能由 packaging 完整覆盖，postEdf 纯属冗余。留着它有两个害处：
// 一是让后来人误以为「作用域靠它注入」，二是 build-tools 探测失败会让
// 构建莫名中断。ponytail 原则：删掉比留着当陷阱好。
//
// tools/post_edf.py 同步删除。

kotlin {
    compilerOptions {
        // 3.2.13: 17 -> 21，与 CI 的 JDK 21 对齐（AGP 8.6 时代是 JDK 17）
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}
