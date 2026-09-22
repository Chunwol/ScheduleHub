package com.moa.schedulehub.feature.schedule.home

import android.content.Context
import android.util.Log
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner

/**
 * 문서 스캐너 모듈을 미리 받아 둔다.
 *
 * 스캐너 본체는 APK 가 아니라 Play 서비스가 들고 있고, **처음 쓸 때 내려받는다.**
 * 그대로 두면 사용자가 `포스터 스캔` 을 처음 누른 순간
 * "Downloading updates to Google Play services…" 화면을 십몇 초 보게 된다.
 * (에뮬레이터에서 실제로 그랬다)
 *
 * 그래서 앱을 켤 때 조용히 먼저 받아 둔다. 실패해도 아무 일도 일어나지 않는다 —
 * 그때 가서 Play 서비스가 알아서 받으므로 예전과 같아질 뿐이다.
 */
object ScannerModuleInstaller {

    /** 한 번 확인했으면 켤 때마다 다시 묻지 않는다 */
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
                        // 첫 스캔 때 Play 서비스가 알아서 받는다. 사용자에게 알릴 일은 아니다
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
