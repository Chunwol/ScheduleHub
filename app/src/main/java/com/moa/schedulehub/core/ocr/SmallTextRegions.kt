package com.moa.schedulehub.core.ocr

import com.moa.schedulehub.core.model.TextLine

/** 작은 글씨가 몰린 구역만 확대한다. 포스터 전체를 여러 번 확대하지 않는다. */
internal object SmallTextRegions {
    data class Region(val left: Int,val top: Int,val width: Int,val height: Int)
    fun plan(width: Int,height: Int,lines: List<TextLine>): List<Region> {
        if(width<300 || height<400)return emptyList()
        val candidates=lines.filter { it.height in 1..18 && it.text.any(Char::isDigit) }
        if(candidates.size<2)return emptyList()
        val w=(width*.58).toInt()
        val h=(height*.40).toInt()
        return listOf(0,height*3/10,height-h).flatMap { top ->
            listOf(0,width-w).map { left -> Region(left,top,w,h) }
        }.map { region ->
            val hits=candidates.count { it.left+it.width/2 in region.left until region.left+w &&
                it.top+it.height/2 in region.top until region.top+h }
            region to hits
        }.filter { it.second>=2 }.sortedByDescending { it.second }.take(3).map { it.first }
    }
}
