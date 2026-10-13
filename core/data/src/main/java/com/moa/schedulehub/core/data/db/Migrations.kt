package com.moa.schedulehub.core.data.db

import androidx.room.migration.Migration

/**
 * DB 를 열 때 등록하는 마이그레이션 전체.
 *
 * v6 에서 구조를 Figma 기준으로 새로 잡았고 v5 이하는 이관하지 않는다(ScheduleDatabase 참고).
 * 그래서 지금은 비어 있다. 버전을 올릴 때마다 여기에 `Migration(6, 7)` 처럼 꼭 붙인다.
 * 빠뜨리면 업데이트한 사용자의 앱이 첫 실행에서 "migration required" 예외로 멈춘다
 * (v6 이상을 지우는 파괴적 초기화는 일부러 껐다).
 *
 * 이전 구조는 core/data/schemas 의 2.json ~ 5.json 에 남아 있다.
 */
internal val ALL_MIGRATIONS: Array<Migration> = emptyArray()
