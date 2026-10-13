# 기능 구조와 저장소

## 입력 처리

사진/스캔 URI → 원본 보관 → ML Kit·PaddleOCR → 규칙 기반 초안 → Gemma 보완 → 원문 대조 → 사용자 확인 → Room 저장.

문서 입력은 `DocumentImporter`가 원본을 복사하고 PDF를 페이지별 OCR로, DOCX/HWPX/TXT를 텍스트로 읽습니다.
구형 HWP·DOC는 직접 해석하지 않습니다. 파일 25MB, PDF 20쪽 등 입력 제한은 구현에 남겨 두었습니다.
추출 실패를 이유로 원문을 버리지 않습니다. QR·주소와 사진/첨부는 일정 자료와 함께 보관합니다.

## DB

Room `schedule.db`, 스키마 버전 6입니다. Figma 화면 기준으로 새로 잡았고 자세한 내용은 [DB_SCHEMA.md](DB_SCHEMA.md)에 있습니다.
v5 이하는 이관하지 않고 비웁니다(설치된 적이 없는 구조라서).

| 테이블 | 내용 | 연결 |
|---|---|---|
| `activities` | 활동: 이름·분류·장소·메모, 완료 시각(`completedAt`, null=진행 중) | 일정과 자료의 상위 묶음 |
| `sources` | 자료: 원문 텍스트, 사진, 요약, 링크, 첨부 | `activityId` 는 선택, 활동 삭제 시 함께 삭제 |
| `events` | 일정: 시작·종료와 시각 유무, 장소, URL, 메모, 완료 시각 | `activityId`·`sourceId` 는 선택. 활동 삭제 시 함께 삭제 |
| `event_reminders` | 일정마다의 알림(시작 몇 분 전) | 일정 삭제 시 함께 삭제 |

외래키를 선언했습니다. 활동을 지우면 일정·자료·알림이 함께 지워지고, 자료를 지우면 일정은 남고 원본 연결만 끊깁니다.
등록은 `WorkspaceRepository.saveImport()` 한 트랜잭션으로 처리합니다. 한 포스터에서 나온 일정은 모두 같은 자료를 가리킵니다.
**활동·일정은 REPLACE 로 저장하지 않습니다.** CASCADE 와 만나면 활동 정보를 고칠 때 하위 일정이 지워집니다.
예정·진행 중·마감 임박은 저장하지 않고 시각으로 계산합니다. 저장하는 상태는 완료 여부뿐입니다.
일정만 삭제했다고 공유 중인 사진을 즉시 삭제하지 않습니다. Application이 자료와 일정의 참조를 함께 확인합니다.

## 화면과 분리한 부분

- Activity·Fragment·XML·위젯 렌더링 → 새 UI에서 작성
- 입력 상태와 명령 → `ImportViewModel`, `WorkspaceViewModel`, `ConfirmViewModel`
- 추출·검증 → `core:ocr`, `core:llm`, `core:model`
- 저장·보관·알림 → `core:data`, `core:document`, `core:reminder`
- 의존성 조립 → `ScheduleHubApp`

기본 모델은 Gemma 3 1B int4입니다. 비교 실험용 모델 코드는 일부 남아 있지만 초기 앱에서 선택하거나 빌드하지 않습니다.
CPU 캐시는 초기화 완료 표시가 일치할 때만 재사용합니다. 데모에서 수정한 플러스 버튼 충돌 방지 로직을 포함했습니다.
