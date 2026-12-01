package com.moa.schedulehub.core.llm

/** 같은 문구의 순수한 분류 결과만 재사용한다. 디스크에 저장하지 않으며 큰 원문은 넣지 않는다. */
internal class TextDecisionCache<V:Any>(private val capacity:Int=512) {
    init { require(capacity>0) }
    private val values=LinkedHashMap<String,V>(capacity,.75f,true)
    fun get(text:String,compute:()->V):V {
        if(text.length>1024)return compute()
        synchronized(values) { values[text] }?.let { return it }
        val result=compute()
        synchronized(values) {
            values[text]=result
            while(values.size>capacity)values.remove(values.keys.first())
        }
        return result
    }
}
