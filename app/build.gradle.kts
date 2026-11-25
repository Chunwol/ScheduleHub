import java.security.MessageDigest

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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true }
    sourceSets["main"].assets.srcDirs(rootProject.file("bundled-ocr"), rootProject.file("config"))
    sourceSets["debug"].assets.srcDir(rootProject.file("bundled-model"))
    androidResources { noCompress += listOf("task", "onnx") }
}

val verifyBundledModels by tasks.registering {
    group = "verification"
    description = "배포 빌드에 필요한 기기 내 모델 파일을 확인합니다."
    doLast {
        val entries = (groovy.json.JsonSlurper().parse(rootProject.file("config/model-assets.json")) as? List<*>)
            ?.map { it as? Map<*, *> ?: error("모델 메타데이터 항목 형식이 올바르지 않습니다") }
            ?: error("모델 메타데이터 목록 형식이 올바르지 않습니다")
        val includeGemma = providers.gradleProperty("schedulehub.requireModels").orNull == "true"
        val required = entries.filter { entry ->
            val path = entry["path"] as? String ?: error("모델 경로가 없습니다")
            path.startsWith("bundled-ocr/") || (includeGemma && path == "bundled-model/models/gemma3-1b-it-int4.task")
        }
        check(required.any { (it["path"] as? String)?.startsWith("bundled-ocr/") == true }) { "OCR 메타데이터가 없습니다" }
        required.forEach { entry ->
            val path = entry["path"] as? String ?: error("모델 경로가 없습니다")
            val file = rootProject.file(path)
            val bytes = (entry["bytes"] as? Number)?.toLong() ?: error("모델 크기가 없습니다: $path")
            val sha256 = entry["sha256"] as? String ?: error("모델 SHA-256이 없습니다: $path")
            check(file.isFile && file.length() == bytes) { "모델을 준비하세요: $path (${bytes} bytes)" }
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            check(actual == sha256) { "모델 SHA-256이 다릅니다: $path" }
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
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)
}
