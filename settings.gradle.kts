pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ScheduleHub"

include(":app")

// 순수 데이터 모델 (안드로이드 의존 없음)
include(":core:model")
// 사진 -> 문자 인식
include(":core:ocr")
include(":third-party:paddle-ocr")
include(":core:document")
// 인식 문자열 -> 일정 항목 추출
include(":core:llm")
// 일정 저장
include(":core:data")
// 마감 알림
include(":core:reminder")

// 인식·확인 상태와 입력 이벤트 (화면은 연결하지 않음)
include(":feature:capture")
// 캘린더·활동·상세 상태와 위젯 데이터 계산
include(":feature:schedule")
