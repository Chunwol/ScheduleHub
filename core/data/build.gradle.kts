plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.moa.schedulehub.core.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// 스키마를 파일로 남긴다. 다음 버전의 마이그레이션을 짤 때 이전 구조를 확인하는 근거가 된다
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(project(":core:model"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    // 사진이 돌아간 채로 저장되지 않게 EXIF 방향을 읽는다
    implementation(libs.androidx.exifinterface)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
}
