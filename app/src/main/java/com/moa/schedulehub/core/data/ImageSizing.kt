package com.moa.schedulehub.core.data

/** 픽셀 크기. android.util.Size 는 JVM 단위 테스트에서 동작하지 않아 따로 둔다 */
internal data class PixelSize(val width: Int, val height: Int)

/**
 * 포스터 사진을 얼마나 줄여 저장할지 계산한다.
 *
 * 폰 카메라 원본은 긴 변이 4000px 을 넘고 한 장에 수 MB 다. 일정마다 그대로 쌓으면 저장 공간을 금방 먹고,
 * 상세 화면에서 열 때 메모리도 크게 쓴다. 포스터 글자를 다시 알아보기에는 긴 변 1600px 이면 충분하다.
 *
 * 비트맵을 다루는 부분과 떼어 둔 건 경계값(딱 1600, 홀수 크기, 0) 계산을 기기 없이 확인하려는 것이다.
 */
internal object ImageSizing {

    const val MAX_LONG_EDGE = 1600

    /**
     * BitmapFactory 에 넘길 inSampleSize.
     *
     * 디코더는 2의 거듭제곱 단위로만 줄여 풀어 준다. 풀린 사진의 긴 변이 [maxLongEdge] 아래로
     * 떨어지지 않는 가장 큰 값을 고른다. 여기서 너무 줄이면 마지막에 다시 늘려야 해서 글자가 뭉개지고,
     * 덜 줄이면 원본 크기 그대로 메모리에 올라온다. 남는 차이는 [targetSize] 로 부드럽게 줄인다.
     *
     * 크기를 모르면(0 이하) 1 을 준다. 그 경우 호출하는 쪽이 어차피 원본 복사로 넘어간다.
     */
    fun inSampleSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): Int {
        if (width <= 0 || height <= 0 || maxLongEdge <= 0) return 1
        val longEdge = maxOf(width, height).toLong()
        // Int 로 두 배씩 올리면 아주 큰 값에서 넘쳐 음수가 된다
        var sample = 1L
        while (longEdge / (sample * 2) >= maxLongEdge) sample *= 2
        return sample.toInt()
    }

    /**
     * 긴 변을 [maxLongEdge] 에 맞춘 저장 크기. 이미 그 이하면 원래 크기 그대로 둔다 (작은 사진을 키우지 않는다).
     *
     * 짧은 변은 비율대로 반올림한다. 가로로 아주 긴 띠 모양 사진이라도 1px 아래로는 내리지 않는다
     * (0px 비트맵은 만들 수 없다). 크기를 모르면 null.
     */
    fun targetSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): PixelSize? {
        if (width <= 0 || height <= 0 || maxLongEdge <= 0) return null
        val longEdge = maxOf(width, height)
        if (longEdge <= maxLongEdge) return PixelSize(width, height)

        val shortEdge = minOf(width, height)
        val scaledShort = ((shortEdge.toLong() * maxLongEdge + longEdge / 2) / longEdge)
            .toInt()
            .coerceAtLeast(1)
        return if (width >= height) {
            PixelSize(maxLongEdge, scaledShort)
        } else {
            PixelSize(scaledShort, maxLongEdge)
        }
    }
}
