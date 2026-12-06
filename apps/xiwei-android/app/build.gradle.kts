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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    // 模拟器冒烟测试读的冻结题集，和桌面 eval.py 是同一份文件
    sourceSets { getByName("androidTest").assets.srcDir(rootDir.resolve("../../packages/xiwei/sets")) }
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
tasks.matching { it.name.matches(Regex("merge\\w*PythonSources")) }.configureEach { dependsOn(syncEngine) }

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
    implementation(libs.mlkit.text.chinese) // 截图读题：中文识别模型打包进 App，离线跑，图片不出手机
    testImplementation(libs.junit)
    androidTestImplementation(libs.mlkit.text.latin) // 只在测试里比一比拉丁识别模型，App 不带
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
