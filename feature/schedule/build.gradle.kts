plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "com.moa.schedulehub.feature.schedule"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    api(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:ocr"))
    implementation(project(":core:llm"))
    implementation(project(":core:document"))
    implementation(project(":core:reminder"))
    implementation(project(":feature:capture"))
    api(libs.mlkit.document.scanner)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
