plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "dev.xiwei.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.xiwei.app"
        minSdk = 26 // Chaquopy 下限是 24；26 起自适应图标不用再备一套位图
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = "0.6.$versionCode"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") } // Python 3.12 只有 64 位；x86_64 给模拟器
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// 手机里跑的 Python 引擎就是 packages/xiwei/xiwei 这一份：构建时同步过来，不在安卓工程里复制源码。
val engineDir = layout.buildDirectory.dir("engine")
val syncEngine by tasks.registering(Sync::class) {
    from(rootDir.resolve("../../packages/xiwei/xiwei")) {
        exclude("server.py", "__pycache__") // 服务端形态要 FastAPI，手机里不用
        into("xiwei")
    }
    into(engineDir)
}
tasks.named("preBuild") { dependsOn(syncEngine) }

chaquopy {
    defaultConfig {
        version = "3.12"
        pip { install("-r", rootDir.resolve("../../packages/xiwei/requirements.txt").path) }
    }
    sourceSets {
        getByName("main") { srcDir(engineDir.get().asFile) }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
