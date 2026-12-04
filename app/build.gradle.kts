import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "MODEL_VARIANT", "\"gemma\"")
        buildConfigField("String", "MEDIAPIPE_VERSION", "\"${libs.versions.mediapipeGenai.get()}\"")
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        debug {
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
    buildFeatures { viewBinding = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    // Gemma 는 설치 파일에 넣지 않는다. 사용자가 받은 .task 파일을 AI 설정에서 가져온다.
    // config 는 모델 크기·SHA-256 메타데이터(model-assets.json)를 앱에서 읽기 위해 넣는다.
    sourceSets["main"].assets.srcDirs(rootProject.file("bundled-ocr"), rootProject.file("config"))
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
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.mlkit.text.recognition.korean)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.mlkit.document.scanner)
    implementation(libs.mediapipe.tasks.genai)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp)
    implementation("org.opencv:opencv:4.12.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.21.1")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)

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

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

// 평가 입력이 바뀌면 이전 시험 결과를 UP-TO-DATE로 재사용하지 않는다.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val files = listOf("SCHEDULEHUB_CORPUS_IN", "SCHEDULEHUB_CORPUS_SECOND", "SCHEDULEHUB_LAYOUT_PROBE_MODEL",
        "SCHEDULEHUB_LABEL_RESPONSES", "SCHEDULEHUB_RELATION_OCR", "SCHEDULEHUB_RELATION_CASES", "SCHEDULEHUB_ROLE_CASES_IN")
    val values = files + listOf("SCHEDULEHUB_CORPUS_OUT", "SCHEDULEHUB_GROUNDED_LABEL_STRATEGY", "SCHEDULEHUB_RELATION_OUT", "SCHEDULEHUB_ROLE_CASES_OUT")
    values.forEach { key -> inputs.property(key, System.getenv(key) ?: "") }
    files.forEach { key -> System.getenv(key)?.let { inputs.file(it).withPropertyName("${key}_contents") } }
}
