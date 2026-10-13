# 일정모아 · ScheduleHub

포스터·공지·첨부 문서에서 일정을 정리하는 Android/Kotlin 프로젝트입니다.
기존 데모의 기능 로직을 옮겼고, 화면과 위젯 디자인은 새로 작업할 수 있도록 제외했습니다.

앱을 실행하면 안내 문구만 나옵니다. 완성된 데모 앱이나 빈 기능 껍데기가 아니라, **기능 모듈과 화면 연결 지점을 준비한 초기 프로젝트**입니다.

## 들어 있는 기능

- ML Kit + PaddleOCR 한국어 인식, 제목 재확인, QR·웹 주소 추출
- Gemma 3 1B 기기 내 분석, 빠른 초안, AI 보완·취소·오류 상태
- PDF·DOCX·HWPX·TXT 첨부와 원본 보관
- 활동별 자료·복수 일정 저장, 수정·삭제, 활동 완료·진행 중 전환
- 달력 날짜 계산, 검색·분류·상태 필터, 활동별 집계, 일정별 알림, 외부 캘린더·공유 인텐트
- 위젯 표시 항목·D-day·다음 갱신 시각 계산

데모 Activity, 화면 XML, 디자인 시스템, 예제 데이터 삽입, 위젯 레이아웃/Provider는 포함하지 않았습니다.
로그인·서버·클라우드 AI 호출·공모전 사이트 수집도 없습니다.

## 시작

JDK 17, Android SDK 36을 사용합니다. Android Studio에서 저장소 루트를 열고 SDK 경로를 설정하세요.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :core:model:test testDebugUnitTest
```

첫 명령은 모델이 없어도 UI 개발용으로 빌드됩니다. OCR 보조 모델과 LLM까지 실행하려면 [모델 준비](docs/SETUP.md)가 필요합니다.
모델은 개발 PC에서 한 번 준비하고 APK에 포함합니다. 앱 사용자가 다운로드하는 방식은 아닙니다.

## 모듈

| 위치 | 내용 |
|---|---|
| `app` | 의존성 조립, 알림·파일 정리 연결, 교체할 기본 진입 화면 |
| `core:model` | 일정·활동·원문 모델, 날짜 계산, 검증 |
| `core:data` | Room 저장소, 원본 사진 보관, 스키마·마이그레이션 |
| `core:ocr`, `third-party:paddle-ocr` | 한국어 OCR, 위치 정보, QR·주소 |
| `core:llm` | 로컬 모델, 추출·병합·원문 대조·캐시 복구 |
| `core:document`, `core:reminder` | 문서 입력, 기기 내 알림 |
| `feature:capture` | 단일 일정 확인·수정 ViewModel |
| `feature:schedule` | 자료 입력, 활동·달력 ViewModel, 공유·스캐너 연결, 위젯 데이터 |

## 팀 작업

- 화면 담당: 새 Activity/Fragment와 XML을 만들고 `StateFlow`를 구독합니다.
- 로직 담당: ViewModel·저장소·인식 모듈을 수정합니다. 색·배치·버튼 코드를 넣지 않습니다.
- 기본 브랜치는 `main`입니다. 작업 브랜치에서 변경한 뒤 PR로 합칩니다.
- 변경마다 GitHub Actions에서 빌드·단위시험을 실행합니다. CI에는 모델과 포스터 표본이 없어 실제 인식 품질은 검사하지 않습니다.

[개발 환경](docs/SETUP.md) · [UI 연결](docs/UI_INTEGRATION.md) · [구조·DB](docs/ARCHITECTURE.md) · [초기 분리 내역](docs/STARTER_BASELINE.md) · [외부 코드·모델 고지](THIRD_PARTY_NOTICES.md)
