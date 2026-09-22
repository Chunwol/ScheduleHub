package com.moa.schedulehub.core.ocr

/** 긴 안내문을 한 화면으로 줄이지 않는다. 겹치는 구간을 두어 경계의 한 줄도 남긴다. */
internal object OcrImageRegions {
    data class Region(val left: Int,val top: Int,val width: Int,val height: Int)
    fun strips(width: Int,height: Int): List<Region> {
        if(width<=0 || height<=0 || height<=width*3L)return emptyList()
        val span=minOf(height,maxOf(width*2,600))
        val stride=maxOf(1,(span*.85).toInt())
        val result=mutableListOf<Region>()
        var top=0
        while(top<height) {
            result+=Region(0,top,width,minOf(span,height-top))
            if(top+span>=height)break
            top+=stride
        }
        return result
    }
    fun scale(width: Int,height: Int): Float = if(maxOf(width,height)>=600)1f else
        (1000f/maxOf(width,height).coerceAtLeast(1)).coerceIn(1f,4f)
}
