package com.moa.schedulehub

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.moa.schedulehub.core.data.createImageStore
import com.moa.schedulehub.core.document.DocumentImporter
import com.moa.schedulehub.core.model.ActivitySource

/**
 * 활동에 붙이는 자료(사진·파일).
 * 일정을 뽑지 않고 그대로 보관만 한다. 고른 Uri 는 그 화면에서만 통하므로 앱 전용 저장소로 복사해 둔다.
 */
suspend fun Context.buildMaterial(uri: Uri, isImage: Boolean): ActivitySource =
    if (isImage) {
        val kept = createImageStore(applicationContext).persist(uri).toString()
        ActivitySource(title = displayName(uri) ?: "사진 자료", imageUri = kept)
    } else {
        val document = DocumentImporter(applicationContext).copy(uri)
        ActivitySource(
            title = document.name,
            attachmentUri = document.uri,
            attachmentName = document.name,
            attachmentMime = document.mime,
        )
    }

/** 목록에 보여 줄 파일 이름. 알 수 없으면 null */
fun Context.displayName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

/** 파일 선택기가 보여 줄 종류 */
val MATERIAL_FILE_TYPES = arrayOf("*/*")
