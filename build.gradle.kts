plugins {
    // AGP 9 起内置 Kotlin 支持（9.3.1 对应 Kotlin 2.2.10），不再应用 kotlin.android
    id("com.android.application") version "9.3.1" apply false
    // 开启 compose 后仍需 Compose Compiler 插件，版本须与内置 Kotlin 对齐
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
