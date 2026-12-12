import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "kr.donian.otpvault"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.donian.otpvault"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.12.1"
    }

    // 릴리즈 서명: 프로젝트 루트의 signing.properties(커밋 금지)가 있을 때만 서명한다. 없으면 기존처럼 무서명 빌드.
    signingConfigs {
        create("release") {
            val propsFile = rootProject.file("signing.properties")
            if (propsFile.exists()) {
                val props = Properties().apply { load(propsFile.inputStream()) }
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (rootProject.file("signing.properties").exists()) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.biometric:biometric:1.1.0")                          // 지문·얼굴 인증
    implementation("com.google.android.gms:play-services-auth:22.0.0")          // 구글 드라이브 접근 허용(AuthorizationClient)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")   // QR 스캔 (카메라 권한 불필요)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")                         // 드라이브 통신
    implementation("androidx.window:window:1.3.0")                                // 폴드 상태 감지
    testImplementation("junit:junit:4.13.2")
}
