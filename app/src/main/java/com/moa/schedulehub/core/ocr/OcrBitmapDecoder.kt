package com.moa.schedulehub.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface

/** 두 OCR에 같은 방향·해상도의 원본을 전달한다. 원본 파일은 변경하지 않는다. */
internal object OcrBitmapDecoder {
    fun decode(context: Context, uri: Uri): Bitmap {
        fun open()=context.contentResolver.openInputStream(uri) ?: error("사진을 열지 못했습니다")
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        open().use { BitmapFactory.decodeStream(it,null,bounds) }
        require(bounds.outWidth>0 && bounds.outHeight>0) { "지원하지 않는 사진입니다" }
        var sample=1
        while(bounds.outWidth.toLong()*bounds.outHeight/(sample.toLong()*sample)>8_000_000)sample*=2
        val decoded=open().use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample }) } ?: error("사진을 읽지 못했습니다")
        val orientation=runCatching { open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1) } }.getOrDefault(1)
        val matrix=Matrix()
        when(orientation) {
            2->matrix.postScale(-1f,1f)
            3->matrix.postRotate(180f)
            4->matrix.postScale(1f,-1f)
            5->{matrix.postRotate(90f);matrix.postScale(-1f,1f)}
            6->matrix.postRotate(90f)
            7->{matrix.postRotate(270f);matrix.postScale(-1f,1f)}
            8->matrix.postRotate(270f)
        }
        if(matrix.isIdentity)return decoded
        return try {
            Bitmap.createBitmap(decoded,0,0,decoded.width,decoded.height,matrix,true).also { if(it!==decoded)decoded.recycle() }
        } catch(error: Throwable) { decoded.recycle(); throw error }
    }
}
