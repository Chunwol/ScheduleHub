package com.moa.schedulehub.core.data

/**
 * 포스터 폴더에서 어떤 파일을 지워도 되는지 정한다. 파일 시스템을 만지지 않는 판단만 여기 둔다.
 *
 * 고아 파일은 이렇게 생긴다. 사진을 복사한 뒤 DB 저장이 실패했을 때, 일정을 지우는 도중 앱이 죽었을 때.
 * 사용자 눈에는 보이지 않으면서 한 장에 수백 KB 씩 저장 공간만 차지한다.
 *
 * 기준은 모두 "애매하면 남긴다" 쪽이다. 사진을 잘못 지우면 되돌릴 수 없고, 잘못 남기면 용량 손해뿐이다.
 * - 이 앱이 붙인 이름([FILE_PREFIX] 로 시작하고 [FILE_EXTENSION] 으로 끝남)이 아니면 건드리지 않는다.
 * - 참조 문자열 어딘가에 파일 이름이 들어 있으면 남긴다. 이름에 UUID 가 들어 있어 다른 파일과 겹칠 일이 없고,
 *   file:// Uri, 절대 경로, 뒤에 쿼리가 붙은 형태 중 무엇으로 저장돼 있어도 알아볼 수 있다.
 * - 만든 지 유예 시간이 안 지났으면 남긴다. persist 로 파일을 만든 뒤 DB 에 들어가기 전의 짧은 틈에
 *   정리가 돌면, 곧 참조될 사진을 지워 버리기 때문이다.
 * - 수정 시각을 모르거나(0 이하) 미래 시각이면 남긴다. 시계가 틀어진 기기에서 나이를 믿을 수 없다.
 */
internal object OrphanPolicy {

    /** [FileImageStore] 가 파일 이름을 만들 때도 이 값을 쓴다. 두 곳이 어긋나면 정리가 멈추거나 엉뚱한 파일을 본다 */
    const val FILE_PREFIX = "poster_"
    const val FILE_EXTENSION = ".jpg"

    /** 사진 복사부터 DB 저장까지는 보통 1초도 안 걸린다. 느린 기기와 백그라운드 지연을 넉넉히 덮는 값 */
    const val DEFAULT_GRACE_MILLIS: Long = 10 * 60 * 1000L

    data class StoredFile(val name: String, val lastModifiedMillis: Long)

    fun isPosterFileName(name: String): Boolean =
        name.length > FILE_PREFIX.length + FILE_EXTENSION.length &&
            name.startsWith(FILE_PREFIX) &&
            name.endsWith(FILE_EXTENSION)

    /**
     * 지울 파일 이름 목록. [files] 순서를 따른다.
     *
     * [referenced] 가 비어 있으면 오래된 포스터는 전부 지워진다. 일정을 모두 지운 경우엔 맞는 동작이지만,
     * DB 를 읽지 못해 빈 집합이 넘어온 경우엔 사고다. 그 구분은 호출하는 쪽이 해야 한다.
     */
    fun filesToDelete(
        files: List<StoredFile>,
        referenced: Set<String>,
        nowMillis: Long,
        graceMillis: Long = DEFAULT_GRACE_MILLIS,
    ): List<String> {
        val grace = graceMillis.coerceAtLeast(0L)
        val references = referenced.filter { it.isNotBlank() }
        return files
            .asSequence()
            .filter { isPosterFileName(it.name) }
            .filter { it.lastModifiedMillis > 0L && nowMillis - it.lastModifiedMillis > grace }
            // 문자열 비교가 가장 비싸서 마지막에 한다
            .filter { file -> references.none { it.contains(file.name) } }
            .map { it.name }
            .toList()
    }
}
