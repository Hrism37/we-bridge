import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// 签名信息只从环境变量读，仓库里不留任何指纹。
// CI 用 GitHub Secrets 注入；本地构建没有这些变量时产出未签名的 release。
val ciStorePath: String? = System.getenv("WBR_KEYSTORE_PATH")
val ciStorePassword: String? = System.getenv("WBR_KEYSTORE_PASSWORD")
val ciKeyAlias: String? = System.getenv("WBR_KEY_ALIAS")
val ciKeyPassword: String? = System.getenv("WBR_KEY_PASSWORD")
val hasCiSigning = !ciStorePath.isNullOrBlank()

android {
    namespace = "com.webridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.webridge.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        resourceConfigurations += listOf("zh", "en")
    }

    signingConfigs {
        if (hasCiSigning) {
            create("ci") {
                storeFile = file(ciStorePath!!)
                storePassword = ciStorePassword
                keyAlias = ciKeyAlias
                keyPassword = ciKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            if (hasCiSigning) signingConfig = signingConfigs.getByName("ci")
            // 小内存构建机上 R8 守护进程容易吃光内存，默认关闭。
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.javasteam)
    implementation(libs.protobuf.java)
    implementation(libs.bcprov)
    // zstd-jni 必须用 aar 变体，否则只会拉到纯 jar，运行时缺 .so
    implementation("com.github.luben:zstd-jni:1.5.7-4@aar")
    implementation(libs.lz4.java)
    implementation(libs.xz)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.shizuku.aidl)
    implementation(libs.zxing.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
