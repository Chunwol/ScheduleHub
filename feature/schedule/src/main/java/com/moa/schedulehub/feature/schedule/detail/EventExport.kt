package com.moa.schedulehub.feature.schedule.detail

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import com.moa.schedulehub.core.model.ScheduleEvent
import java.io.File
import java.time.ZoneId

/**
 * 일정을 앱 밖으로 내보낸다.
 *
 * 이 앱만의 캘린더에 갇혀 있으면 평소 쓰는 구글·삼성 캘린더와 따로 놀게 된다.
 * 권한 없이 쓸 수 있는 "캘린더 앱에 추가" 인텐트로 넘기고,
 * 친구에게 보낼 때는 글과 포스터 사진을 같이 공유한다.
 */
object EventExport {

    /** 캘린더 앱의 새 일정 화면을 채워서 연다. 저장은 사용자가 그 앱에서 누른다 */
    fun calendarInsertIntent(event: ScheduleEvent, zone: ZoneId = ZoneId.systemDefault()): Intent {
        val window = EventTimeWindow.of(event)
        return Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, event.title)
            .putExtra(CalendarContract.Events.EVENT_LOCATION, event.place.orEmpty())
            .putExtra(CalendarContract.Events.DESCRIPTION, ShareText.description(event))
            .apply {
                if (window != null) {
                    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, window.allDay)
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, window.start.atZone(zone).toInstant().toEpochMilli())
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, window.end.atZone(zone).toInstant().toEpochMilli())
                }
            }
    }

    /** 공유 시트. 포스터 사진이 있으면 같이 붙인다 */
    fun shareIntent(context: Context, event: ScheduleEvent): Intent {
        val text = ShareText.message(event)
        val image = event.imageUri
            ?.let(Uri::parse)
            ?.takeIf { it.scheme == "file" }
            ?.path
            ?.let(::File)
            ?.takeIf { it.exists() }
            ?.let { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }

        val send = Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_SUBJECT, event.title)
            .putExtra(Intent.EXTRA_TEXT, text)
        if (image != null) {
            send.type = "image/jpeg"
            send.putExtra(Intent.EXTRA_STREAM, image)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            send.type = "text/plain"
        }
        return Intent.createChooser(send, null)
    }
}
