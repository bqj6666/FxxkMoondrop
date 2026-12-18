// 根构建脚本：仅声明插件版本（apply false），模块各自 apply
plugins {
    id("com.android.application") version "9.4.1" apply false
    // AGP 9.x 内置 Kotlin 从根 classpath 读取 Kotlin Gradle 插件版本以对齐 kotlin-stdlib:2.4.10；
    // 移除此声明会回落到 AGP 自带的 Kotlin 2.2.0 编译器并在 2.4.0 metadata 上编译失败。
    id("org.jetbrains.kotlin.android") version "2.4.10" apply false
}
