package com.moa.schedulehub.feature.schedule.home

import android.content.Context
import android.util.Log
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning

object ScannerModuleInstaller {

    @Volatile
    private var done = false

    fun ensureInstalled(context: Context, scanner: GmsDocumentScanner) {
        if (done) return
        done = true

        val client = ModuleInstall.getClient(context)
        client.areModulesAvailable(scanner)
            .addOnSuccessListener { result ->
                if (result.areModulesAvailable()) {
                    Log.i(TAG, "스캐너 모듈 이미 있음")
                    return@addOnSuccessListener
                }
                Log.i(TAG, "스캐너 모듈 미리 받는 중")
                client.installModules(
                    ModuleInstallRequest.newBuilder().addApi(scanner).build()
                )
                    .addOnSuccessListener {
                        Log.i(TAG, "스캐너 모듈 준비 완료")
                    }
                    .addOnFailureListener {

                        Log.w(TAG, "미리 받기 실패 (첫 사용 때 받게 됨): ${it.message}")
                        done = false
                    }
            }
            .addOnFailureListener {
                Log.w(TAG, "모듈 확인 실패: ${it.message}")
                done = false
            }
    }

    private const val TAG = "ScannerModuleInstaller"
}

object DocumentScannerFactory {
    fun create() = GmsDocumentScanning.getClient(
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(false)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build(),
    )
}
