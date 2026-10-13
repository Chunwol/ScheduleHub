# DB 스키마 v6 (Figma "진짜 완성 버전" 기준)

기준은 기존 코드가 아니라 **Figma 화면**이다. 코드에만 있고 Figma에 없는 것(참여 중단, 일정 취소, 활동 색)은 넣지 않았다.
구현과 시험이 끝났다. 이 문서의 DDL은 Room이 내보낸 `core/data/schemas/.../6.json` 과 같다.

## 관계

```
activities (활동) 1 ──< N events (일정) 1 ──< N event_reminders (알림)
     │                      │
     └── 1 ──< N sources (자료) <── N ─┘   (events.sourceId = 이 일정을 뽑아낸 원본)
```

| 관계 | 삭제 규칙 | Figma 근거 |
|---|---|---|
| activities → events | CASCADE | "이 활동에 포함된 모든 일정과 자료가 함께 삭제" |
| activities → sources | CASCADE | 위와 같음 |
| sources → events.sourceId | SET NULL | 자료를 지워도 일정은 남는다 |
| events → event_reminders | CASCADE | 일정을 지우면 알림도 사라진다 |

활동 없이 저장하는 "일정만 등록"은 `events.activityId = NULL` 이다.

## DDL (SQLite / Room)

```sql
CREATE TABLE activities (
  id          INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  title       TEXT    NOT NULL,
  category    TEXT    NOT NULL,        -- CONTEST|COMPETITION|EMPLOYMENT|SCHOOL|CLUB|ETC (enum 이름)
  place       TEXT,
  memo        TEXT    NOT NULL,
  completedAt TEXT,                    -- NULL = 진행 중, 값 있음 = 진행 완료
  createdAt   TEXT    NOT NULL
);
CREATE INDEX index_activities_completedAt ON activities(completedAt);
CREATE INDEX index_activities_category    ON activities(category);

CREATE TABLE sources (                 -- Figma 의 "자료"
  id             INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  activityId     INTEGER,              -- NULL = 일정만 등록한 원본
  title          TEXT    NOT NULL,
  imageUri       TEXT,
  text           TEXT    NOT NULL,     -- OCR 또는 붙여넣은 원문
  summary        TEXT    NOT NULL,
  link           TEXT,
  createdAt      TEXT    NOT NULL,
  attachmentUri  TEXT,
  attachmentName TEXT,
  attachmentMime TEXT,
  FOREIGN KEY (activityId) REFERENCES activities(id) ON DELETE CASCADE
);
CREATE INDEX index_sources_activityId ON sources(activityId);

CREATE TABLE events (
  id               INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  activityId       INTEGER,
  sourceId         INTEGER,
  title            TEXT    NOT NULL,
  category         TEXT    NOT NULL,
  startAt          TEXT    NOT NULL,   -- ISO-8601. 시작일 * (필수)
  timeSpecified    INTEGER NOT NULL,   -- 0 = 날짜만, 시각 모름
  endAt            TEXT,               -- 마감일
  endTimeSpecified INTEGER NOT NULL,   -- "선택 안함" 이면 0
  place            TEXT,
  link             TEXT,               -- URL
  memo             TEXT,
  completedAt      TEXT,               -- NULL = 미완료, 값 있음 = 일정 완료
  createdAt        TEXT    NOT NULL,
  FOREIGN KEY (activityId) REFERENCES activities(id) ON DELETE CASCADE,
  FOREIGN KEY (sourceId)   REFERENCES sources(id)    ON DELETE SET NULL
);
CREATE INDEX index_events_activityId  ON events(activityId);
CREATE INDEX index_events_sourceId    ON events(sourceId);
CREATE INDEX index_events_startAt     ON events(startAt);
CREATE INDEX index_events_completedAt ON events(completedAt);
CREATE INDEX index_events_category    ON events(category);

CREATE TABLE event_reminders (
  eventId       INTEGER NOT NULL,
  minutesBefore INTEGER NOT NULL,      -- 0 = 일정 시간, 10, 30, 60, 1440, 직접 설정
  PRIMARY KEY (eventId, minutesBefore),
  FOREIGN KEY (eventId) REFERENCES events(id) ON DELETE CASCADE
);
```

## 상태: 화면에는 4개, 저장하는 건 1개

Figma에는 **예정 · 진행 중 · 마감 임박 · 완료** 네 가지가 보인다. 저장하는 것은 사용자가 누른 완료(`completedAt`) 하나뿐이고,
나머지는 시각으로 계산한다. **끝난 일정은 완료다.** 그래서 네 상태가 빠짐없이 나뉘고 마이 도넛의 합이 전체와 맞는다.

| 상태 | 일정의 규칙 (위에서부터 먼저 맞는 것) |
|---|---|
| 완료 | `completedAt != null` (사용자가 미리 눌렀다) **또는** 끝난 일정 (종료 시각이 지났다) |
| 진행 중 | 이미 시작했다 (`지금 ≥ startAt`) |
| 마감 임박 | 아직 시작 전이고 `0 ≤ D-day ≤ 3` (`Dday.URGENT_DAYS`, 시작일 기준. Figma 의 D-3 칩과 같은 값) |
| 예정 | 위에 해당하지 않는 나머지 |

"끝났다"의 기준: 종료 시각을 적었으면 그 시각, 종료가 날짜만 있으면 그날 끝(23:59), 종료가 없으면 시작한 날 끝.

날짜만 아는 일정(`timeSpecified = 0`)은 시작 시각이 없어서 당일을 이렇게 본다. 하루짜리(마감일처럼 시작일 = 종료일)는 그날 하루 `마감 임박`이고,
여러 날에 걸친 일정은 시작일이 되면 `진행 중`이다.

**마이 화면 도넛**은 칸이 서로 겹치지 않아야 하는데 위 규칙이 이미 위에서부터 한 칸에만 넣으므로 따로 우선순위를 둘 필요가 없다.
반면 일정 상세 화면은 `예정` 칩과 `D-3` 칩을 따로 보여 준다. 칩은 규칙이 아니라 표시이고, D-day 는 상태와 별개로 계산한다.

**"일정 완료" 토글의 용도**: 끝나기 전에 미리 끝낸 일정을 치운다 (예: 마감 전에 이미 제출한 일정이 `마감 임박` 으로 계속 뜨지 않게).
일정 목록의 "미완료" 탭은 완료가 아닌 것(예정 + 진행 중 + 마감 임박)이다.

저장하지 않는 이유:
- 예정 → 마감 임박 → 진행 중 → 완료는 시간이 지나면 저절로 바뀐다. 저장하면 자정마다 갱신해야 하고, 못 하면 낡은 상태가 남는다.
- `completedAt` 과 따로 두면 서로 어긋날 수 있다 (예: 완료인데 `예정`).
- 한 일정에 `예정` 과 `D-3` 이 동시에 보이는 Figma 와 맞지 않는다.

사용자가 직접 바꾸는 상태는 **활동의 진행 중/완료**와 **일정의 완료 토글** 둘뿐이다. 둘 다 `completedAt` 으로 표현한다.
활동은 모든 일정이 끝나도 저절로 완료되지 않는다 (Figma 에 "진행 상태 변경"이 따로 있다).

현재 `monthStats`는 해당 월에 시작하는 **일정 건수**를 센다. 활동 수 통계와는 구분한다. 활동 기준으로 바꾸는 경우에도 스키마는 바뀌지 않는다.

## 확정한 것

| 결정 | 스키마에 미친 영향 |
|---|---|
| 활동 상태는 **진행 중 / 완료** 둘뿐 (참여 중단 없음) | `status` 칸 없이 `completedAt` (NULL = 진행 중) |
| 일정 상태는 **완료 토글**뿐 (취소 없음) | `completedAt` 하나 |
| 시작일 필수 (`*`) | `events.startAt NOT NULL`. 날짜를 못 읽은 초안은 사용자가 채워야 저장된다 |
| **알림은 일정마다** | `event_reminders`. 알림 끔 = 행 없음. 전역 설정 없음 |
| 분류는 Figma 6종 하나로 활동·일정 공통 | enum 이름으로 저장 |

## Figma 화면과 칸의 대응

| 화면 | 테이블.칸 |
|---|---|
| 인식 결과 / 일정 수정 | events.title, category, startAt+timeSpecified, endAt+endTimeSpecified, place, link(URL), memo |
| 일정 상세 | events.* + 원본(`sources` via sourceId) + 일정 완료 토글(`completedAt`) |
| 알림 설정 (일정 상세 ⋮ 메뉴) | event_reminders |
| 활동 추가 / 정보 수정 | activities.title, category, place, memo |
| 활동 목록 (진행 중 / 완료 탭) | `activities.completedAt IS NULL` / `IS NOT NULL`. "일정 2개 · 자료 2개" 는 집계 |
| 활동 상세 — 일정 / 상세 정보 / 자료 | events / activities 칸 / sources |
| 자료 추가 (사진·앨범·텍스트·파일) | sources. 종류는 칸이 아니라 값으로 구한다: `attachmentUri` 있으면 파일, `imageUri` 있으면 사진, 아니면 텍스트 (`ActivitySource.kind`) |
| 활동 진행 상태 변경 → 완료 | 한 트랜잭션에서 `activities.completedAt` 와 하위 `events.completedAt`(미완료인 것만) 설정 |

## 저장하지 않는 값 (계산)

| 값 | 계산 |
|---|---|
| 예정 / 진행 중 / 마감 임박 / (끝난 일정의) 완료 | 위 "상태" 표 |
| 일정 목록의 "미완료" 탭 | 완료가 아닌 것 (위 "상태" 표). 끝난 일정은 `completedAt` 이 비어 있어도 완료라서 SQL 한 줄로는 못 거른다 |
| 활동 카드의 "다음 일정", 개수 | events / sources 집계 |
| 달력의 날짜별 점 | 그날 events 의 category |
| 카테고리·활동 색 | `Category.color` (UI 가 덮어쓸 수 있다). DB 에 색을 두지 않는다 |
| 일정의 원본 사진·글자, 활동 이름 | 읽을 때 `sources`·`activities` 에서 합친다 (`ScheduleEvent.imageUri/sourceText/activityTitle`) |

카테고리는 **라벨이 아니라 enum 이름**으로 저장한다. 기존에는 `공모전` 같은 라벨을 그대로 넣어서, Figma 안에서도
`학교 활동 / 학교생활 / 학교 생활` 로 철자가 갈렸다. `Category.parse` 가 세 철자와 옛 분류(특강·학사·봉사·문화)를 모두 받는다.

## 앱이 지켜야 하는 규칙 (DB가 막지 못하는 것)

- **알림 기준 시각**: `timeSpecified = 0` 인 일정은 시각을 모르므로 오전 9시를 기준으로 `minutesBefore` 를 뺀다.
- **새 일정의 기본 알림**: `ScheduleEvent.DEFAULT_REMINDERS = [1440, 60]` (1일 전 + 1시간 전). 저장할 때 행으로 들어간다. 기본값은 DB 가 아니라 앱이 정한다.
- **종료는 시작보다 늦어야 한다**: `EventRules.validate(event)`로 화면과 저장소가 같은 검사를 한다. 시간이 없는 시작은 그날 시작, 시간이 없는 종료는 그날 끝으로 비교하므로 같은 날의 날짜만 입력해도 저장된다.
- **활동 삭제**는 FK CASCADE 가 하위를 지운다. 이미지·첨부 파일은 DB 가 못 지우므로 기존 `OrphanPolicy` 정리가 계속 필요하다.
- **활동·일정은 REPLACE 로 저장하지 않는다.** REPLACE 는 "지우고 다시 넣기"라서 CASCADE 와 만나면 활동 정보를 고칠 때 하위 일정·자료·알림이 전부 지워진다. 같은 스키마에서 실제로 재현해 확인했고, `@Insert` 와 `@Update` 로 나눠서 막았다.
- **`copy(endAt = …)` 는 `endTimeSpecified` 를 다시 계산하지 않는다.** 파생 기본값은 생성자에서만 계산된다 (`timeSpecified` 도 같다). 시각 유무를 바꿀 때는 값을 직접 넘긴다.

## v5 와의 관계

| v5 | v6 |
|---|---|
| 카테고리 8종 + 활동 종류 5종 | 6종 하나 (공모전·대회·취업·학교생활·동아리·기타). 활동과 일정이 같은 값을 쓴다 |
| FK·인덱스 없음 | FK 와 인덱스 |
| `events.imageUri`, `events.sourceText` 가 일정마다 복사됨 | 삭제. 원본은 `sources` 한 곳 |
| `activities.kind·description·color·status` | `category·memo`, 색 삭제, `place`·`completedAt` 추가 |
| `events.status`(ACTIVE·COMPLETED·CANCELLED) | `completedAt` |
| 종료 시각 유무를 모름 | `endTimeSpecified` |
| 알림은 앱이 고정 규칙으로 계산 | `event_reminders` |

**v5 데이터는 이관하지 않는다.** Starter 앱은 어떤 기기에도 설치된 적이 없고, 기준이 Figma 라서 옛 값을 옮길 대상이 없다.
`ScheduleDatabase` 가 `fallbackToDestructiveMigrationFrom(1, 2, 3, 4, 5)` 로 v5 이하만 비운다. 이 목록에 새 버전을 더하면 안 된다 (v6 이상은 반드시 마이그레이션을 쓴다).

## 시험

- `core/model` `CategoryAndStatusTest`, `core/llm` `CategoryGuesserTest` — 분류·상태 규칙 (JVM)
- `core/data` `ScheduleDatabaseTest` — 실제 SQLite(에뮬레이터)에서 28건: CASCADE·SET NULL, 활동 수정 시 하위 보존, 활동 완료 전파,
  한 포스터의 일정 여러 개가 원본 하나를 공유, 저장 실패 시 전체 취소, 시작일 필수, 알림 저장·읽기

  `./gradlew :core:data:connectedDebugAndroidTest` (기기 또는 에뮬레이터 필요)

## 아직 하지 않은 것

- AI 프롬프트의 분류 목록(공모전·특강·학사·동아리·취업·봉사·문화·기타)은 그대로다. 모델이 `대회`로는 답하지 않고,
  `CategoryGuesser` 가 글의 낱말로 대회를 가려낸다. 프롬프트를 바꾸면 542장 회귀 평가를 다시 돌려야 한다.
- UI. 화면은 이 DB 위에 새로 연결한다 (`docs/UI_INTEGRATION.md`).

## 화면 로직 연결

- 상태 필터·월별 통계·활동의 다음 일정은 `EventPhase`를 함께 쓴다. `completedAt`이 없어도 끝난 일정은 완료로 나온다.
- `WorkspaceViewModel`에서 활동 카드·상세·날짜별 목록을 제공한다. 화면은 별도로 집계하지 않는다.
- 알림 예약은 `ScheduleEvent.reminders`를 읽는다. 설정 변경 시 다시 예약하고, 알림을 끄거나 일정을 완료·삭제하면 취소한다.
- 작성 중 화면을 복원할 때도 일정 분류, 시작·종료 시각 유무, 알림 설정을 유지한다.
