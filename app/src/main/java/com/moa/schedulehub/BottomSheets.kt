package com.moa.schedulehub

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog

private val DANGER_RED = Color.rgb(227, 78, 78)

/**
 * 하단에서 올라오는 선택 시트의 한 줄. desc 가 있으면 이름 아래에 작은 설명을 붙인다.
 * tint 를 주면 아이콘을 그 색으로 칠해 옅은 원 안에 넣고, danger 는 삭제처럼 조심할 줄을 빨갛게 보인다.
 */
class SheetItem(
    val icon: Int,
    val label: String,
    val desc: String? = null,
    val tint: Int? = null,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 제목과 카드형 선택지를 가진 하단 시트. 카드를 누르면 시트가 닫히고 바로 동작이 실행된다.
 * caption 은 제목 위의 작은 글씨, showCancel 은 맨 아래 "취소" 버튼이다.
 */
fun Context.showSheet(
    title: String,
    items: List<SheetItem>,
    caption: String? = null,
    showCancel: Boolean = false,
) {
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
        if (caption != null) {
            addView(TextView(context).apply {
                text = caption
                textSize = 12f
                setTextColor(Color.rgb(136, 136, 136))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
        }
        addView(TextView(context).apply {
            text = title
            textSize = 18f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.BLACK)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(18) })

        items.forEachIndexed { i, item ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = dp(52)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = shape(Color.WHITE, 8, if (item.danger) Color.rgb(246, 208, 208) else line)
                val iconColor = if (item.danger) DANGER_RED else item.tint
                if (iconColor != null) {
                    // 색을 입힌 아이콘은 같은 색의 옅은 원 안에 넣는다
                    addView(ImageView(context).apply {
                        setImageResource(item.icon)
                        imageTintList = ColorStateList.valueOf(iconColor)
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.argb(28, Color.red(iconColor), Color.green(iconColor), Color.blue(iconColor)))
                        }
                    }, LinearLayout.LayoutParams(dp(36), dp(36)))
                } else {
                    addView(ImageView(context).apply { setImageResource(item.icon) }, LinearLayout.LayoutParams(dp(22), dp(22)))
                }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    addView(TextView(context).apply {
                        text = item.label
                        textSize = 14f
                        setTextColor(if (item.danger) DANGER_RED else Color.DKGRAY)
                    })
                    if (item.desc != null) {
                        addView(TextView(context).apply {
                            text = item.desc
                            textSize = 12f
                            setTextColor(Color.rgb(136, 136, 136))
                        })
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                setOnClickListener { dialog.dismiss(); item.onClick() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i < items.lastIndex) bottomMargin = dp(8) })
        }

        if (showCancel) {
            addView(TextView(context).apply {
                text = "취소"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.DKGRAY)
                background = shape(Color.rgb(243, 245, 247), 12)
                isClickable = true
                isFocusable = true
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)).apply { topMargin = dp(14) })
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
fun Context.showAddSheet(activityId: Long = 0L, initialDate: String? = null) {
    if (activityId != 0L) return showMethodSheet(activityId, standalone = false)
    showSheet(
        "추가",
        listOf(
            SheetItem(R.drawable.nav_activity, "활동 추가", "문서나 포스터에서 여러 일정을 한 번에 정리해요") { showMethodSheet(0L, standalone = false) },
            SheetItem(R.drawable.nav_schedule, "단일 일정 추가", "일정 하나만 따로 추가해요") {
                showMethodSheet(0L, standalone = true, initialDate = initialDate)
            },
        ),
    )
}

private fun Context.showMethodSheet(activityId: Long, standalone: Boolean, initialDate: String? = null) {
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
                initialDate?.let { putExtra(ScheduleEditActivity.EXTRA_INITIAL_DATE, it) }
            })
        }
    }
    showSheet(if (single) "단일 일정 추가" else "활동 추가", items)
}

/** 흰 바탕에 둥근 모서리로 대화상자를 띄운다 (모든 확인 창이 같은 모양이 되게) */
fun AlertDialog.showRounded() {
    show()
    window?.setBackgroundDrawable(GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = 16f * context.resources.displayMetrics.density
    })
}

/** 삭제 확인 창. 모든 화면이 같은 문구와 버튼 색을 쓴다 */
fun Context.showDeleteConfirm(message: String, onConfirm: () -> Unit) {
    val dialog = AlertDialog.Builder(this)
        .setTitle("정말 삭제하시겠습니까?")
        .setMessage(message)
        .setNegativeButton("취소", null)
        .setPositiveButton("삭제") { _, _ -> onConfirm() }
        .create()
    dialog.showRounded()
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.DKGRAY)
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.rgb(227, 78, 78))
}

/**
 * 카드를 꾹 눌렀을 때 뜨는 수정·삭제 시트. 무엇을 누른 건지(일정/활동)와 각 동작이 하는 일을 보여 주고,
 * 삭제는 한 번 더 확인한다. kind 는 "일정" 또는 "활동"
 */
fun Context.showItemMenu(
    title: String,
    deleteMessage: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    kind: String = "일정",
) {
    val isActivity = kind == "활동"
    showSheet(
        title,
        listOf(
            SheetItem(
                R.drawable.ic_edit_pen, "$kind 수정",
                if (isActivity) "이름·분류·장소·메모를 고쳐요" else "제목·날짜·장소·메모를 고쳐요",
                tint = Color.rgb(57, 125, 167),
            ) { onEdit() },
            SheetItem(
                R.drawable.ic_trash, "$kind 삭제",
                if (isActivity) "포함된 일정과 자료도 함께 삭제돼요" else "삭제하면 되돌릴 수 없어요",
                danger = true,
            ) { showDeleteConfirm(deleteMessage, onDelete) },
        ),
        caption = "선택한 $kind",
        showCancel = true,
    )
}

/** ⋮ 메뉴의 한 줄 */
class MenuRow(val label: String, val icon: Int, val color: Int = Color.DKGRAY, val onClick: () -> Unit)

/** 일정·활동 상세의 ⋮ 버튼이 같은 모양으로 열리는 작은 메뉴 */
fun Context.showPopupMenu(anchor: View, rows: List<MenuRow>) {
    val density = resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(10).toFloat()
        }
        elevation = dp(6).toFloat()
    }
    val popup = PopupWindow(content, dp(176), WRAP_CONTENT, true).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = true
        elevation = dp(8).toFloat()
    }

    rows.forEachIndexed { i, row ->
        if (i > 0) {
            content.addView(
                View(this).apply { setBackgroundColor(Color.rgb(231, 231, 231)) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1))
            )
        }
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            isClickable = true
            isFocusable = true
            addView(ImageView(context).apply {
                setImageResource(row.icon)
                imageTintList = ColorStateList.valueOf(row.color)
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
            addView(TextView(context).apply {
                text = row.label
                textSize = 14f
                setTextColor(row.color)
            })
            setOnClickListener { popup.dismiss(); row.onClick() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
    }

    popup.showAsDropDown(anchor, -(dp(176) - anchor.width), -dp(4))
}
