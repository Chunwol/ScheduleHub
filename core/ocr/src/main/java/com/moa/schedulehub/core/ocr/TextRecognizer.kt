package com.moa.schedulehub.core.ocr

import android.net.Uri
import com.moa.schedulehub.core.model.RecognizedText

/** 사진에서 글자를 읽는다. 구현을 갈아 끼울 수 있게 인터페이스로 둔다. */
interface TextRecognizer {

    /**
     * @return 읽어낸 줄들과 각 줄의 글자 크기.
     *         줄바꿈은 포스터의 줄 구분을 그대로 살린다.
     *         글자 크기는 뒤에서 제목을 고를 때 쓴다.
     */
    suspend fun recognize(imageUri: Uri): Result<RecognizedText>
}
