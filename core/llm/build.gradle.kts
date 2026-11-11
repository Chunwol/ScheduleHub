plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.moa.schedulehub.core.llm"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "MODEL_VARIANT", "\"gemma\"")
        buildConfigField("String", "MEDIAPIPE_VERSION", "\"${libs.versions.mediapipeGenai.get()}\"")
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.coroutines.android)
    // 온디바이스 모델 실행
    implementation(libs.mediapipe.tasks.genai)
    // 클라우드 AI 호출 (수업에서 쓴 Retrofit + Gson)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.json)
}

// 평가 입력이 바뀌면 이전 시험 결과를 UP-TO-DATE로 재사용하지 않는다.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val files = listOf("SCHEDULEHUB_CORPUS_IN", "SCHEDULEHUB_CORPUS_SECOND", "SCHEDULEHUB_LAYOUT_PROBE_MODEL",
        "SCHEDULEHUB_LABEL_RESPONSES", "SCHEDULEHUB_RELATION_OCR", "SCHEDULEHUB_RELATION_CASES", "SCHEDULEHUB_ROLE_CASES_IN")
    val values = files + listOf("SCHEDULEHUB_CORPUS_OUT", "SCHEDULEHUB_GROUNDED_LABEL_STRATEGY", "SCHEDULEHUB_RELATION_OUT", "SCHEDULEHUB_ROLE_CASES_OUT")
    values.forEach { key -> inputs.property(key, System.getenv(key) ?: "") }
    files.forEach { key -> System.getenv(key)?.let { inputs.file(it).withPropertyName("${key}_contents") } }
}
