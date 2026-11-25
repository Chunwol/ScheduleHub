package com.moa.schedulehub

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.moa.schedulehub.core.data.createImageStore
import com.moa.schedulehub.core.document.DocumentImporter
import com.moa.schedulehub.core.model.ActivitySource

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

fun Context.displayName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

val MATERIAL_FILE_TYPES = arrayOf("*/*")
