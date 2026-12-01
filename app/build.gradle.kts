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
