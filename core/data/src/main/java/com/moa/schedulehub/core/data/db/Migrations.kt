package com.moa.schedulehub.core.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 -> v2: 신청 링크(link) 칸 추가.
 *
 * 전에는 스키마가 바뀌면 DB 를 통째로 비웠다. 사용자가 모아 둔 일정이 앱 업데이트 한 번에
 * 사라지는 건 받아들일 수 없어서, 칸 하나 늘리는 변경은 기존 행을 그대로 두는 ALTER TABLE 로 처리한다.
 * 이미 저장된 일정의 link 는 null 로 남는다. 포스터를 다시 읽지 않는 한 채울 방법이 없다.
 */
internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE events ADD COLUMN link TEXT")
    }
}

/** v2 -> v3: 사용자가 직접 관리하는 진행 상태를 추가한다. 기존 일정은 모두 진행 중이다. */
internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE events ADD COLUMN status TEXT NOT NULL DEFAULT 'ACTIVE'")
    }
}

/**
 * DB 를 열 때 등록하는 마이그레이션 전체.
 *
 * 버전을 올리면 여기에 새 마이그레이션을 꼭 붙인다. 빠뜨리면 업데이트한 사용자의 앱이
 * 첫 실행에서 "migration required" 예외로 멈춘다 (올리는 쪽 파괴적 초기화는 일부러 껐다).
 */
internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS activities (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL, description TEXT NOT NULL, color TEXT NOT NULL, createdAt TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sources (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, activityId INTEGER, title TEXT NOT NULL, imageUri TEXT, text TEXT NOT NULL, summary TEXT NOT NULL, link TEXT, createdAt TEXT NOT NULL)")
        db.execSQL("ALTER TABLE events ADD COLUMN activityId INTEGER")
        db.execSQL("ALTER TABLE events ADD COLUMN sourceId INTEGER")
        db.execSQL("ALTER TABLE events ADD COLUMN timeSpecified INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE events SET timeSpecified = 1 WHERE substr(startAt,12,5) != '00:00'")
    }
}
internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sources ADD COLUMN attachmentUri TEXT")
        db.execSQL("ALTER TABLE sources ADD COLUMN attachmentName TEXT")
        db.execSQL("ALTER TABLE sources ADD COLUMN attachmentMime TEXT")
    }
}
internal val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
