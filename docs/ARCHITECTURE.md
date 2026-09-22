# 기능 구조와 저장소

## 입력 처리

사진/스캔 URI → 원본 보관 → ML Kit·PaddleOCR → 규칙 기반 초안 → Gemma 보완 → 원문 대조 → 사용자 확인 → Room 저장.

문서 입력은 `DocumentImporter`가 원본을 복사하고 PDF를 페이지별 OCR로, DOCX/HWPX/TXT를 텍스트로 읽습니다.
구형 HWP·DOC는 직접 해석하지 않습니다. 파일 25MB, PDF 20쪽 등 입력 제한은 구현에 남겨 두었습니다.
추출 실패를 이유로 원문을 버리지 않습니다. QR·주소와 사진/첨부는 일정 자료와 함께 보관합니다.

## DB

Room `schedule.db`, 스키마 버전 5입니다. 과거 스키마와 마이그레이션을 유지했습니다.

| 테이블 | 내용 | 연결 |
|---|---|---|
| `activities` | 공모전·대회·과제·팀플 묶음, 상태·설명 | 여러 자료와 일정의 상위 묶음 |
| `sources` | 원문 텍스트, 사진, 요약, 링크, 첨부 | `activityId`는 선택 |
| `events` | 개별 날짜·시간·단계·상태 | `activityId`, `sourceId`는 선택 |

연결은 nullable ID로 표현하며 DB 외래키 제약을 선언한 구조는 아닙니다.
등록은 `WorkspaceRepository.saveImport()` 한 트랜잭션으로 처리합니다.
활동을 중단하면 기본 캘린더/알림에서 제외하고, 원문과 기록은 보관합니다.
일정만 삭제했다고 공유 중인 사진을 즉시 삭제하지 않습니다. Application이 자료와 일정의 참조를 함께 확인합니다.

## 화면과 분리한 부분

- Activity·Fragment·XML·위젯 렌더링 → 새 UI에서 작성
- 입력 상태와 명령 → `ImportViewModel`, `WorkspaceViewModel`, `ConfirmViewModel`
- 추출·검증 → `core:ocr`, `core:llm`, `core:model`
- 저장·보관·알림 → `core:data`, `core:document`, `core:reminder`
- 의존성 조립 → `ScheduleHubApp`

기본 모델은 Gemma 3 1B int4입니다. 비교 실험용 모델 코드는 일부 남아 있지만 초기 앱에서 선택하거나 빌드하지 않습니다.
CPU 캐시는 초기화 완료 표시가 일치할 때만 재사용합니다. 데모에서 수정한 플러스 버튼 충돌 방지 로직을 포함했습니다.
