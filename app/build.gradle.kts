plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.moa.schedulehub"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.moa.schedulehub"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        debug {
            // 기존 데모 앱/일정 데이터를 덮어쓰지 않고 UI 개발용으로 따로 설치한다.
            applicationIdSuffix = ".starter"
            versionNameSuffix = "-dev"
            ndk { abiFilters += "x86_64" }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures { viewBinding = true }
    sourceSets["main"].assets.srcDirs(rootProject.file("bundled-model"), rootProject.file("bundled-ocr"))
    androidResources { noCompress += listOf("task", "onnx") }
}

val verifyBundledModels by tasks.registering {
    group = "verification"
    description = "배포 빌드에 필요한 기기 내 모델 파일을 확인합니다."
    doLast {
        val required = mapOf(
            "bundled-model/models/gemma3-1b-it-int4.task" to 554_661_243L,
            "bundled-ocr/ocr/det/inference.onnx" to 4_826_518L,
            "bundled-ocr/ocr/rec/inference.onnx" to 13_418_787L,
            "bundled-ocr/ocr/digits/inference.onnx" to 7_848_423L,
        )
        required.forEach { (path, bytes) ->
            check(rootProject.file(path).length() == bytes) { "모델을 준비하세요: $path (docs/SETUP.md 참고)" }
        }
        listOf("det", "rec", "digits").forEach { name ->
            check(rootProject.file("bundled-ocr/ocr/$name/inference.yml").isFile) { "OCR 설정 없음: $name" }
        }
        check(rootProject.file("bundled-ocr/ocr/LICENSE-PaddleOCR.txt").isFile) { "OCR 라이선스 파일이 없습니다" }
    }
}
tasks.matching { it.name == "preReleaseBuild" ||
    (it.name == "preDebugBuild" && providers.gradleProperty("schedulehub.requireModels").orNull == "true")
}.configureEach { dependsOn(verifyBundledModels) }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:ocr"))
    implementation(project(":core:llm"))
    implementation(project(":core:reminder"))
    implementation(project(":core:document"))
    implementation(project(":feature:capture"))
    implementation(project(":feature:schedule"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.kizitonwose.calendar)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.kotlinx.coroutines.android)
}
