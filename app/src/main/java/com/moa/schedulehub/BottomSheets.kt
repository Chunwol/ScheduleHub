package com.moa.schedulehub

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog

/** 하단에서 올라오는 선택 시트의 한 줄 */
class SheetItem(val icon: Int, val label: String, val onClick: () -> Unit)

/**
 * 제목과 카드형 선택지를 가진 하단 시트. 카드를 누르면 시트가 닫히고 바로 동작이 실행된다.
 */
fun Context.showSheet(title: String, items: List<SheetItem>) {
    val dialog = BottomSheetDialog(this)
    val density = resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val line = Color.rgb(225, 225, 225)

    fun shape(fill: Int, radius: Int, stroke: Int? = null, topOnly: Boolean = false) =
        GradientDrawable().apply {
            setColor(fill)
            val r = dp(radius).toFloat()
            if (topOnly) cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) else cornerRadius = r
            if (stroke != null) setStroke(dp(1), stroke)
        }

    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(24))
        background = shape(Color.WHITE, 24, topOnly = true)

        addView(View(context).apply { background = shape(Color.rgb(180, 180, 180), 4) },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(24)
            })
        addView(TextView(context).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.BLACK)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(18) })

        items.forEachIndexed { i, item ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(14), 0, dp(14), 0)
                background = shape(Color.WHITE, 8, line)
                addView(ImageView(context).apply { setImageResource(item.icon) }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(TextView(context).apply {
                    text = item.label
                    textSize = 14f
                    setTextColor(Color.DKGRAY)
                    setPadding(dp(12), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                setOnClickListener { dialog.dismiss(); item.onClick() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(52)).apply { if (i < items.lastIndex) bottomMargin = dp(8) })
        }
    }
    dialog.setContentView(box)
    // 시트 바탕을 투명하게 해 위쪽 둥근 모서리가 보이게 한다
    (box.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)
    dialog.show()
}

/**
 * + 버튼. 먼저 활동을 만들지 단일 일정을 넣을지 고르고, 이어서 문서 촬영·사진 선택·직접 입력을 고른다.
 * activityId를 주면 그 활동 안의 단일 일정 추가로 바로 방식 선택부터 시작한다.
 */
fun Context.showAddSheet(activityId: Long = 0L) {
    if (activityId != 0L) return showMethodSheet(activityId, standalone = false)
    showSheet(
        "추가",
        listOf(
            SheetItem(R.drawable.nav_activity, "활동 추가") { showMethodSheet(0L, standalone = false) },
            SheetItem(R.drawable.nav_schedule, "단일 일정 추가") { showMethodSheet(0L, standalone = true) },
        ),
    )
}

private fun Context.showMethodSheet(activityId: Long, standalone: Boolean) {
    val single = standalone || activityId != 0L
    fun open(method: String) = startActivity(
        Intent(this, ImportActivity::class.java)
            .putExtra("importMethod", method)
            .putExtra("standalone", standalone)
            .apply { if (activityId != 0L) putExtra("activityId", activityId) }
    )
    val items = mutableListOf(
        SheetItem(R.drawable.camera_ic, "문서 촬영") { open("CAMERA") },
        SheetItem(R.drawable.photo_icon, "사진 선택") { open("ALBUM") },
    )
    // 활동은 문서 촬영·사진 선택으로만 만든다. 직접 입력은 단일 일정에만 있다
    if (single) {
        items += SheetItem(R.drawable.self_ic, "직접 입력") {
            startActivity(Intent(this, ScheduleEditActivity::class.java).apply {
                if (activityId != 0L) putExtra("activityId", activityId)
            })
        }
    }
    showSheet(if (single) "단일 일정 추가" else "활동 추가", items)
}

/** 카드를 꾹 눌렀을 때 뜨는 수정·삭제 모달. 삭제는 한 번 더 확인한다 */
fun Context.showItemMenu(title: String, deleteMessage: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(arrayOf("수정", "삭제")) { _, which ->
            if (which == 0) onEdit() else {
                val confirm = androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("정말 삭제하시겠습니까?")
                    .setMessage(deleteMessage)
                    .setNegativeButton("취소", null)
                    .setPositiveButton("삭제") { _, _ -> onDelete() }
                    .create()
                confirm.show()
                confirm.window?.setBackgroundDrawable(GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = 16f * resources.displayMetrics.density
                })
            }
        }
        .create()
    dialog.show()
    dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = 16f * resources.displayMetrics.density
    })
}
