# XML 화면 연결

기본 `MainActivity`와 `activity_main.xml`은 실행 확인용입니다. 새 화면으로 교체하세요.
원래 데모의 Activity/디자인 코드에 의존하지 않습니다.

## 자료 입력 → 확인 → 저장

`ImportViewModel`은 `AndroidViewModel`입니다. `ScheduleHubApp`의 `CaptureEntryPoint`를 사용합니다.
`by viewModels<ImportViewModel>()`로 만들고 `repeatOnLifecycle(STARTED)`에서 `state`를 구독합니다.
새 Activity/Fragment 모듈에는 AndroidX activity/fragment KTX 및 lifecycle-runtime 의존성을 추가하세요.

| 사용자 조작 | 호출 |
|---|---|
| 사진/스캔 결과 | `setImage(uri)` |
| 파일 선택 | `attach(uri)` |
| 텍스트 입력 | `input(text)` |
| 분석 | `analyze()` |
| AI 기다리지 않기 | `stopRefining()` |
| 자료 이름 수정 | `sourceTitle(text)` |
| 활동 이름 수정 | `activityName(text)` |
| 활동 선택 | `destination(NEW / EXISTING / STANDALONE, id)` |
| 일정 수정·선택 | `revise(index, event)` / `select(index)` |
| 저장 | `save()` |

`working`, `refining`, `progress`, `aiOutcome`, `error`, `saving`, `saved`를 구분해서 표시합니다.
AI 보완이 끝나기 전에 초안을 보여줄 수 있고, 사용자가 바꾼 항목은 덮어쓰지 않습니다.
프로그램에서 입력칸을 갱신할 때 TextWatcher가 이를 수동 수정으로 처리하지 않도록 가드를 둡니다.
화면 재생성 시 `saveState(Bundle)` / `restore(Bundle)`도 연결하세요.

스캔은 `DocumentScannerFactory.create()`와 `ScannerModuleInstaller.ensureInstalled()`를 사용합니다.
화면에서 `getStartScanIntent(activity)`를 실행하고 `GmsDocumentScanningResult`의 이미지 URI를 넘깁니다.
Photo Picker와 OpenDocument 결과는 위의 `setImage`·`attach`로 넘기면 됩니다.
별도 기본 카메라 화면이나 수동 초점 UI는 포함하지 않았습니다.

## 캘린더·활동

`WorkspaceViewModel(createWorkspaceRepository(context), app.eventRepository)`를 ViewModelProvider.Factory에서 생성합니다.
`state`에서 화면에 필요한 값을 꺼내 씁니다.

| 화면 | 읽을 값 | 조작 |
|---|---|---|
| 캘린더 | `month`, `cells`, `eventsByDate`, `selectedEvents` | `selectDate`, `moveMonth`, `goToday` |
| 일정 목록 | `listEvents`, `dayGroups` | `filterEvents(OPEN / UPCOMING / ONGOING / DONE)` |
| 활동 목록 | `activityCards` (활동·일정 수·자료 수·다음 일정) | `filterActivities(ACTIVE / COMPLETED)` |
| 활동 상세 | `activityDetail(id)` (없으면 null) | `saveActivity`, `setActivityStatus`, `deleteActivity` |
| 일정 수정·완료 | `workspace.events` | `saveEvent`, `setEventStatus`, `deleteEvent` |
| 알림 설정 | 일정의 `reminders` | `setReminders(id, minutesBefore)` |
| 월별 통계 | `stats` (일정 상태별·분류별 건수) | `moveMonth` |

검색은 `search`, 분류 선택은 `filterCategory`입니다. 분류를 해제할 때는 null을 넘깁니다.
일정 목록의 상태 필터는 캘린더에 영향을 주지 않습니다. 완료된 활동의 일정을 달력에도 표시하려면 `showArchived(true)`를 호출합니다.
완료된 활동에 속한 일정은 일정 목록의 `DONE` 탭에서 볼 수 있습니다.
`stats`는 검색 결과가 아니라 해당 월에 시작하는 전체 **일정 건수**입니다. 활동 수로 표시하면 안 됩니다.

화면이 다시 보일 때와 화면을 켜 둔 동안 분마다 `refreshTime()`을 호출합니다. 날짜가 바뀌거나 일정이 끝나면 DB를 고치지 않고 상태만 다시 계산합니다.
기존 `HomeViewModel`을 쓰는 화면도 `setFilter`·`refreshTime`을 사용하고, 날짜별 목록은 `state.dayGroups`로 받습니다.
활동 상태는 진행 중과 완료 둘뿐입니다. **완료로 바꾸면 하위 일정도 모두 완료**되고, 진행 중으로 되돌려도 일정의 완료는 그대로입니다.
활동 삭제(`WorkspaceRepository.deleteActivity`)는 일정·자료·알림을 함께 지우며 되돌릴 수 없습니다. 확인 문구를 꼭 띄우세요.
일정은 **시작일이 없으면 저장되지 않습니다**(`IllegalArgumentException`). 날짜를 못 읽은 초안은 사용자가 채우게 하세요.
알림은 일정마다이고 `ScheduleEvent.reminders`(시작 몇 분 전, 0=일정 시간)로 읽고 씁니다. 새 일정은 1일 전·1시간 전이 기본이며 빈 목록이 알림 끔입니다.
분류는 `Category` 여섯 가지(공모전·대회·취업·학교생활·동아리·기타)를 활동과 일정이 같이 씁니다. 활동 분류는 `activityCategory(Category)`로 바꿉니다.
예정·진행 중·마감 임박·완료는 `event.phase(state.now)`로 표시합니다. 목록 필터와 통계도 같은 함수를 씁니다.

시각 선택을 비워 둔 경우에는 `timeSpecified`·`endTimeSpecified`를 각각 false로 저장합니다. `endAt`만 copy하면 시각 유무가 따라 바뀌지 않습니다.
`ConfirmViewModel`에서는 `onStartChanged(value, timeSpecified = false)` 또는 `onEndChanged(value, timeSpecified = false)`를 호출합니다.
종료 시간이 없는 같은 날 마감은 저장할 수 있고, 두 시각이 명시된 경우 종료가 시작보다 늦어야 합니다.

한 일정만 편집하는 기존 흐름에는 `ConfirmViewModel`, 목록/상세에는 `HomeViewModel`과 `DetailViewModel`도 사용할 수 있습니다.
알림 권한은 일정 저장 후 화면에서 요청하세요. 알림 클릭의 `ReminderContract.EXTRA_EVENT_ID`를 새 상세 화면으로 전달합니다.

## 위젯

`WidgetContent.build(events, today, limit)`, `MidnightRefresh.nextAt(now)`, `RenderGate`를 사용합니다.
레이아웃과 RemoteViews, AppWidgetProvider, 매니페스트 등록, 자정 알람 예약은 UI 담당자가 연결합니다.
현재 초기 앱에는 홈 화면에 추가할 위젯이 없습니다. 예전 위젯 디자인을 숨겨 둔 상태가 아닙니다.
일정 변경 감지는 `createWorkspaceRepository(context).observe()`에 연결하면 됩니다.

## 공유·원문

`EventExport`가 외부 캘린더 등록 및 공유 인텐트를 만듭니다. 저장은 사용자가 외부 앱에서 확정합니다.
`DocumentOpener.openIntent()`는 보관된 첨부 파일을 여는 인텐트를 반환합니다. 실패 안내와 `startActivity`는 새 화면에서 처리합니다.
앱 정보 화면에는 `LlmModel.LICENSE_NOTICE` 및 `assets/licenses`의 고지를 연결하세요.
