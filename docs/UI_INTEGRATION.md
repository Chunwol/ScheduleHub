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
`state`의 `month`, `cells`, `selectedEvents`, `activities`, `workspace.sources`를 사용합니다.
선택·검색은 `selectDate`, `moveMonth`, `goToday`, `search`, `showArchived`로 연결합니다.
저장은 `saveActivity`, `saveEvent`, `setActivityStatus`, `setEventStatus`, `deleteEvent`로 연결합니다.
참여 중단은 삭제가 아닙니다. `ActivityStatus.STOPPED`로 바꾸며 원문과 지난 일정은 남습니다.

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
