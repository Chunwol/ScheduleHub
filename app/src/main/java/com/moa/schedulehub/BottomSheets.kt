package com.moa.schedulehub

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog

/** 하단에서 올라오는 선택 시트의 한 줄 */
class SheetItem(val icon: Int, val label: String, val onClick: () -> Unit)

/** 제목과 선택지 몇 줄을 가진 하단 시트를 띄운다. 줄을 누르면 시트가 닫히고 동작이 실행된다 */
fun Context.showSheet(title: String, items: List<SheetItem>) {
    val dialog = BottomSheetDialog(this)
    val density = resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(24))
        addView(TextView(context).apply {
            text = title
            textSize = 16f
            setTextColor(Color.parseColor("#161616"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        items.forEach { item ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(0, dp(14), 0, dp(14))
                addView(ImageView(context).apply { setImageResource(item.icon) }, LinearLayout.LayoutParams(dp(26), dp(26)))
                addView(TextView(context).apply {
                    text = item.label
                    textSize = 15f
                    setTextColor(Color.parseColor("#222222"))
                    setPadding(dp(16), 0, 0, 0)
                })
                setOnClickListener { dialog.dismiss(); item.onClick() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }
    dialog.setContentView(box)
    dialog.show()
}

/**
 * 캘린더·일정 탭의 + 버튼. 문서 촬영, 사진 선택, 직접 입력 중 하나를 고르면
 * 등록 화면이 그 방식으로 바로 시작한다 (방식 고르는 단계를 건너뛴다).
 */
fun Context.showSourceAddSheet() {
    fun open(method: String) = startActivity(Intent(this, ImportActivity::class.java).putExtra("importMethod", method))
    showSheet(
        "자료 추가",
        listOf(
            SheetItem(R.drawable.camera_ic, "문서 촬영") { open("CAMERA") },
            SheetItem(R.drawable.photo_icon, "사진 선택") { open("ALBUM") },
            SheetItem(R.drawable.self_ic, "직접 입력") { open("MANUAL") },
        ),
    )
}
