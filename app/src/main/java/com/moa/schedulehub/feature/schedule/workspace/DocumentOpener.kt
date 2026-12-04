package com.moa.schedulehub.feature.schedule.workspace

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object DocumentOpener {
    fun ownedFile(context:Context,uri:String): Result<File> =
        runCatching {
            val file=File(requireNotNull(Uri.parse(uri).path)).canonicalFile
            require(file.parentFile==File(context.filesDir,"documents").canonicalFile && file.isFile)
            file
        }

    fun openIntent(context:Context,uri:String,mime:String?): Result<Intent> =
        runCatching {
            val file=ownedFile(context,uri).getOrThrow()
            val shared=FileProvider.getUriForFile(context,"${context.packageName}.fileprovider",file)
            Intent(Intent.ACTION_VIEW).setDataAndType(shared,mime ?: "application/octet-stream")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}
