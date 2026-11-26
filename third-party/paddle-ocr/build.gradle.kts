plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "com.paddle.ocr"
    compileSdk = 36
    defaultConfig { minSdk = 26; consumerProguardFiles("proguard-rules.pro") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    sourceSets["main"].apply {
        java.srcDir("src/java")
        manifest.srcFile("src/AndroidManifest.xml")
    }
}
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.21.1")
    implementation("org.opencv:opencv:4.12.0")
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
