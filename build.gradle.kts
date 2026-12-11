// 顶层构建脚本：使用谷歌官方 AGP + Kotlin 插件
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
