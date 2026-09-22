package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ScheduleRole

/** 날짜 모양을 읽는 파서와, 캘린더에 넣을 항목을 고르는 판단을 분리한다. */
internal object ScheduleSemantics {
    private val roleCache=TextDecisionCache<ScheduleRole>()
    private val headingCache=TextDecisionCache<Boolean>()
    private val audienceNote=Regex("[（(][가-힣A-Za-z\\s·]{1,20}대상[）)]")
    private fun withoutAudience(text:String)=text.replace(audienceNote,"")
    /** 참가비 표의 행 이름. 금액·할인율 자체를 날짜나 시각으로 취급하지 않는다. */
    fun registrationTier(text: String): String? {
        val label=Regex("^[\\[（(]?(일반등록|얼리버드할인|학생[/·]?단체할인|학생할인|단체할인)(?=$|[\\[(（:：\\]）)]|\\d)")
            .find(text.replace(Regex("\\s+"),""))?.groupValues?.get(1) ?: return null
        return when(label) {
            "얼리버드할인" -> "얼리버드 할인"
            "학생/단체할인", "학생·단체할인", "학생단체할인" -> "학생 단체 할인"
            "학생할인" -> "학생 할인"
            "단체할인" -> "단체 할인"
            else -> label
        }
    }
    private val nonEvent = Regex("출생|생년월일|창립일|설립일|최초\\s*게시|게시\\s*일자|최종\\s*수정|저작권|copyright|준법\\s*감시|심사필|심의필|매년.*기념", RegexOption.IGNORE_CASE)
    private val eligibility = Regex("(?:이후|이전|이내)\\s*(?:출생|창업|설립)|(?:자격|연령|나이)\\s*기준")
    private val workEligibility = Regex("(?:이후|이전|이내)(?:에)?(?:촬영|제작)(?:한|된)작품|(?:촬영|제작)한작품에한함")
    private val englishStage=Regex("^(APPLY|RUN|FINAL[ _]?DAY)(?=$|[:：\\s]|20\\d{2}[./년])",RegexOption.IGNORE_CASE)
    private val exchangeLabel=Regex("^[·•▪●-]*(?:활동일정[·•▪●-]*)?([가-힣]{2,12}교류)(?=$|[:：]|(?:20\\d{2}|\\d{2})[.년])")
    private fun englishLabel(text:String)=englishStage.find(text.trim().trimStart('/',' ','·','•'))?.groupValues?.get(1)
    private val roles = listOf(
        Regex("합격자?\\s*발표|결과\\s*발표|당선작발표|수상작선정|선정\\s*및\\s*발표|발표\\s*일|(?:^|[(])발표(?:[:：|ㅣ]|$)|선정자개별통보") to ScheduleRole.ANNOUNCEMENT,
        Regex("서류\\s*(?:양식)?\\s*제출|(?:작품|결과물|논문|기획서|제안서|과제|최종본)\\s*제출|제출\\s*(?:기간|기한|마감)") to ScheduleRole.SUBMISSION,
        Regex("신청|접수|공모기간|모집\\s*(?:기간|기한|마감|시작)|참가(?:팀)?모집") to ScheduleRole.APPLICATION,
        Regex("심사|검증|서면평가|발표평가|온라인투표") to ScheduleRole.REVIEW,
        Regex("면접") to ScheduleRole.INTERVIEW,
        Regex("교육(?!원|청|부|관|센터|기관)|발대식|오리엔테이션|멘토링") to ScheduleRole.EDUCATION,
        Regex("공고|문제제시|세부일정안내") to ScheduleRole.NOTICE,
        Regex("일시|일자|개최|행사|대회|시상|공연|설명회|운영지원|활동|플로깅|서포터즈|토크콘서트|박람회|축제|특강|챔피언십|결선|본선|예선|팀빌딩|과제해결|프로그램기간|프로젝트수행기간|한글주간|한마당|전시|경품지급|탐방일정|집결시간") to ScheduleRole.EVENT,
    )
    fun nonEvent(text: String): Boolean = nonEvent.containsMatchIn(text) || eligibility.containsMatchIn(text) ||
        workEligibility.containsMatchIn(text.replace(Regex("\\s+"),"")) ||
        Regex("(?:베스트셀러|주간베스트|판매순위).*기준").containsMatchIn(text.replace(" ","")) ||
        Regex("(?:카드|경품|쿠폰|상품권).*?(?:사용가능기간|유효기간)").containsMatchIn(text.replace(" ",""))
    fun role(text:String):ScheduleRole=roleCache.get(text) { roleUncached(text) }
    private fun roleUncached(text: String): ScheduleRole {
        englishLabel(text)?.let { return if(it.equals("APPLY",ignoreCase=true))ScheduleRole.APPLICATION else ScheduleRole.EVENT }
        val compact=withoutAudience(text).replace(Regex("\\s+"),"")
        if(exchangeLabel.containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("^면접심사(?=$|[:：\\d])").containsMatchIn(compact))return ScheduleRole.INTERVIEW
        if(Regex("^질의(?:응답|답변)(?=$|[:：\\d])").containsMatchIn(compact))return ScheduleRole.NOTICE
        if(Regex("^일정협의(?=$|[:：\\d])").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("^최종선정(?:일|발표)?(?=$|[:：\\d])").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("면접(?:대상)?자발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("(?:시나리오|과제)(?:접수|제출)(?:마감)?").containsMatchIn(compact))return ScheduleRole.SUBMISSION
        if(Regex("(?:선발|선정|합격)?결과안내").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("(?:중간|최종|성과)공유회").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("신입단원워크[숍샵]").containsMatchIn(compact))return ScheduleRole.EDUCATION
        if(Regex("(?:\\d+차)?(?:온라인|최종)?심사발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("(?:기업공모)?아이템공개").containsMatchIn(compact))return ScheduleRole.NOTICE
        if(Regex("참여기간|참가비납부").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("사전테스트").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("(?:부스|현장)운영").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("캠프(?:일정|기간)").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("^본선[:：].{1,50}발표심사").containsMatchIn(compact))return ScheduleRole.REVIEW
        if(Regex("선발(?:결과)?발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("(?:본선|최종)?(?:참가|진출|선정)(?:팀|자)발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("^(?:온라인|오프라인)?(?:사전)?OT(?=$|[:：\\d])",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EDUCATION
        if(compact.contains("플리마켓"))return ScheduleRole.EVENT
        if(Regex("파견(?:기간|일정)").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("(?:사전|사후)?콘텐츠제작(?:및|[·/])발행").containsMatchIn(compact))return ScheduleRole.EVENT
        if(registrationTier(compact)!=null)return ScheduleRole.APPLICATION
        if(Regex("지원(?:기간|기한|마감)").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("(?:교육)?자료(?:배포|제공)").containsMatchIn(compact))return ScheduleRole.NOTICE
        if(compact.contains("제출물준비"))return ScheduleRole.EVENT
        if(Regex("스크리닝|운영진검토").containsMatchIn(compact))return ScheduleRole.REVIEW
        if(compact.contains("세부안내") && compact.contains("개별안내"))return ScheduleRole.NOTICE
        if(Regex("(?:\\d+차)?심사[（(]PT발표[）)]",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.REVIEW
        if(Regex("예심(?:날짜|일시|일정|기간|$)").containsMatchIn(compact))return ScheduleRole.REVIEW
        if(Regex("(?i)(?<![A-Z0-9])[O0]\\.T\\.?(?![A-Z])").containsMatchIn(compact))return ScheduleRole.EDUCATION
        if(compact.contains("선발자공지"))return ScheduleRole.ANNOUNCEMENT
        if(compact.contains("참가등록"))return ScheduleRole.APPLICATION
        if(compact.contains("페스티벌"))return ScheduleRole.EVENT
        if(Regex("^(?:상장(?:및|[·/]))?수료증발급$").matches(compact))return ScheduleRole.EVENT
        if(Regex("^(?:본선|결선)(?:제안서|기획서|계획서)(?:제출)?$").matches(compact))return ScheduleRole.SUBMISSION
        if(Regex("(?:최종)?PT(?:발표)?(?:및|[·/])시상|오프라인발표(?:및|[·/])시상",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("(?:선발자|선정자|참가자)(?:는)?(?:\\d{1,2}[./]\\d{1,2})?개별(?:공지|통보)").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("제작일정|입주기간").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("서류(?:평가|심사|합격)(?:결과)?발표|면접결과발표|선정공지|선정결과|최종선발").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("개별(?:이메일|문자|메일)[&·및문자]*발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("본선발표(?:및|[·/])최종심사|서류평가").containsMatchIn(compact))return ScheduleRole.REVIEW
        if(Regex("모집일자|응모일정").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("수여식|수료식|성과공유|캠프$").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("\\d{1,2}[./월]\\d{1,2}.*(?:\\s|[·*])모집(?:\\s|[·*]|$)").containsMatchIn(text))return ScheduleRole.APPLICATION
        if(compact.contains("면접일정") && Regex("개별안내|일정안내|일정통보").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("최종발표(?:및|[·/])시상(?:식)?").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("^[•·]?\\d+차선발$").matches(compact))return ScheduleRole.ANNOUNCEMENT
        if(payoutHeading(text))return ScheduleRole.EVENT
        if(Regex("서류발표|심사및발표|심사결과발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("서류검토").containsMatchIn(compact))return ScheduleRole.REVIEW
        if(Regex("결과제출").containsMatchIn(compact))return ScheduleRole.SUBMISSION
        if(Regex("작품접수(?!일정)").containsMatchIn(compact))return ScheduleRole.SUBMISSION
        if(Regex("일경험(?:일정|기간)|해단식").containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("서포터즈모집").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("출품기간|모집개요|공모마감|지원서마감").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("공모전안내").containsMatchIn(compact))return ScheduleRole.NOTICE
        if(Regex("첫정기회의|정기회의|첫모임|중간모임|프로젝트기간").containsMatchIn(compact))return ScheduleRole.EVENT
        // '본선 진출팀 발표: 날짜 / 예선 서면평가를 통해 선발'에서 설명보다 표제를 우선한다.
        val prefix=compact.substringBefore(Regex("(?:(?:20)?\\d{2}[./년]\\d{1,2}[./월]|\\d{1,2}[./월]\\d{1,2})").find(compact)?.value ?: "\u0000")
        if(prefix.isNotBlank() && prefix.length<compact.length) {
            val prefixRole=role(prefix)
            if(prefixRole!=ScheduleRole.UNKNOWN)return prefixRole
        }
        if(Regex("신청자.*(?:개별문자|개별연락|개별통지).*발송").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("(?:^|[^A-Z])OT(?:$|[^A-Z])",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EDUCATION
        if(Regex("모집기간(?:및|[·/])합격자발표").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("PPT제출",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.SUBMISSION
        if(Regex("(?:^|[※·(])PT발표",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EVENT
        if(compact.contains("면접"))return ScheduleRole.INTERVIEW
        if(Regex("발표(?:심사|평가)(?!결과)").containsMatchIn(compact) && !compact.contains("결과발표"))return ScheduleRole.REVIEW
        if(Regex("(?:홈페이지|웹페이지|사이트).*?(?:오픈|개설)").containsMatchIn(compact))return ScheduleRole.NOTICE
        if(Regex("(?:예선|본선|최종|결과|공모|합격|선정|당선|당첨|수상|진출)(?:자|작|팀|통과작|선정작|진출팀)?발표|\\d+차발표|공모결과|발표및(?:시상|수상)").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        val extraEvent=Regex("\\d+강(?:및\\d+강)?|입장마감|고도화일정|MEETUP|세미나|컨퍼런스|해커톤|버스킹|페스타|FESTIVAL|IDEATHON|DAY\\d+|킥오프|성장캠프|성과공유회|여행|\\d+박\\d+일|작품반출|^운영$",RegexOption.IGNORE_CASE).containsMatchIn(compact)
        if(Regex("최종발표").containsMatchIn(compact))return ScheduleRole.ANNOUNCEMENT
        if(Regex("인터뷰").containsMatchIn(compact))return ScheduleRole.INTERVIEW
        if(Regex("응모기간|공모기한|모집일정|DUEDATE|\\d+차서류(?!심사|평가)|모집(?=[:：|]|\\d|$)",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("등록(?:기간|마감|기한)|모집공고|신청시작|APPLICATIONPERIOD|REGISTRATION(?:PERIOD|DEADLINE)",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(Regex("^(?:DATE|DATETIME)(?:$|[:：]|20\\d{2})",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EVENT
        if(Regex("^(?:온라인)?(?:이론|실습)(?:$|교육|20\\d{2}|\\d{1,2}월)").containsMatchIn(compact))return ScheduleRole.EDUCATION
        // '모집기간 및 합격자발표' 표제 아래의 기간은 모집이다. 발표일은 별도 근거가 필요하다.
        if(Regex("모집기간(?:및|[·/])합격자발표").containsMatchIn(compact))return ScheduleRole.APPLICATION
        if(compact.contains("문제발표및과제해결"))return ScheduleRole.EVENT
        if(Regex("개소식|출범식|포럼|서밋|컨벤션|상영|랩투어|오픈랩|교수면담|연구실면담|FORUM|BOOTCAMP|^프로젝트$",RegexOption.IGNORE_CASE).containsMatchIn(compact))return ScheduleRole.EVENT
        roles.firstOrNull { it.first.containsMatchIn(compact) }?.second?.let { return it }
        // 명시된 단계가 없을 때만 '합격자는 ... 이메일로 통보'를 결과 안내로 읽는다.
        val notification=Regex("(?:합격자|선정자|선발자|당선자).{0,100}?(?:통보|통지|안내|발표)(?!없|하지않|하지못)").find(compact)
        if(notification!=null && !Regex("(?:불합격자|미선정자|미선발자|미당선자)|(?:통보|통지|안내|발표)(?:를|는)?(?:하지않|하지못|없)").containsMatchIn(compact))
            return ScheduleRole.ANNOUNCEMENT
        return if(extraEvent)ScheduleRole.EVENT else ScheduleRole.UNKNOWN
    }
    fun unresolved(text: String): Boolean = Regex("또는|택\\s*[일1]|추후\\s*확정|미정|[（(]예정[）)]|(?:일|시|분|[0-9]|[)）])[. \\t]*(?:예정|이내|이후|0후)|(?:수료식|시상식|발대식|본선|결선|개최|최종발표)\\s*예정|진행\\s*예정|별도\\s*공지|충원\\s*시.*(?:마감|모집)|조기\\s*마감|마감\\s*예정|안내\\s*예정|오픈\\s*예정|일정\\s*조율\\s*후|활동일\\s*선택\\s*가능|면접\\s*시간.*추후\\s*공지|(?:OT|오리엔테이션|면접|교육).{0,50}추후\\s*(?:변동|변경)\\s*가능").containsMatchIn(text) ||
        Regex("(?:오전|오후)(?!\\s*\\d)(?=\\s*(?:$|[~〜–—)）-]))").containsMatchIn(text) ||
        Regex("모집\\s*완료\\s*시\\s*까지").containsMatchIn(text) ||
        Regex("(?<=[일)）0-9])\\s*or\\s*(?=\\d)",RegexOption.IGNORE_CASE).containsMatchIn(text)
    private fun payoutHeading(text:String)=text.replace(Regex("\\s+"),"")
        .matches(Regex("^[•·]?(?:수료증(?:및혜택)?|혜택)지급$"))
    fun heading(text:String):Boolean=headingCache.get(text) { headingBare(withoutAudience(text)) }
    private fun headingBare(text: String): Boolean {
        // 옆 열의 안내 문장이나 채점 기준은 날짜를 붙일 일정 표제가 아니다.
        // 날짜와 함께 적힌 문장 자체의 역할 판정에는 이 제한을 적용하지 않는다.
        val compact=text.replace(Regex("\\s+"),"")
        if(Regex("(?:습니다|합니다|됩니다|해요|돼요|있어요|없어요|주세요|하세요|바랍니다)[.!?。…]*$").containsMatchIn(compact) ||
            compact.matches(Regex("(?:[0-9]+[.)·:-]?)?(?:심사|평가|선정|선발)(?:기준|항목|요소|방식)(?:안내)?")))return false
        return compact.matches(Regex("(?:상장(?:및|[·/]))?수료증발급")) ||
        (Regex("(?:일시|일자|날짜|기간|일정)\\s*(?:및|[·/])\\s*(?:장소|방법)$").containsMatchIn(text) &&
            heading(text.replace(Regex("\\s*(?:및|[·/])\\s*(?:장소|방법)$"),""))) ||
        payoutHeading(text) || text.length <= 35 && role(text) != ScheduleRole.UNKNOWN &&
        !Regex("\\d+\\s*개월|접속|신청서\\s*작성|지원서\\s*작성|접수\\s*후|클릭|검색|시간\\s*미만").containsMatchIn(text) &&
        !Regex("매주|매일").containsMatchIn(text) &&
        !Regex("[>→⇒]").containsMatchIn(text) &&
        !(text.replace(" ","").length>10 && text.trim().endsWith("모집") && !Regex("기간|기한|일정|마감").containsMatchIn(text)) &&
        text.replace(" ","") !in setOf("대회일정","공모일정","전체일정") &&
        !Regex("필수|대상|인원|방법|장소|혜택|주제|내역|가능|누구나|기관사정|변경될|변동될|활동비|공연비|지원금|사례비|교육비|수당|하러가기|바로가기|확인서|발급|시스템|교육장|센터|남기는|통해|취지|주요\\s*활동").containsMatchIn(text) &&
        (role(text)!=ScheduleRole.EVENT || text.replace(Regex("\\([^)]*\\)|\\s+"),"").length<=8 ||
            Regex("FESTIVAL|IDEATHON|FINAL[ _]?DAY|DAY\\s*\\d+|컨벤션|킥오프|성장캠프|성과공유회|플리마켓|콘텐츠.*제작|현장운영",RegexOption.IGNORE_CASE).containsMatchIn(text) ||
            Regex("기간|일시|일자|날짜|시상|운영지원|과제해결|프로젝트|탐방일정|집결시간|서포터즈|플로깅|제출물준비").containsMatchIn(text.replace(" ","")))
    }

    fun title(remaining: String, context: String, fallback: String): String {
        englishLabel(context)?.let { return it.replace('_',' ').uppercase() }
        val compact=withoutAudience(context).replace(Regex("\\s+"),"")
        if(role(context)==ScheduleRole.EVENT && compact.startsWith("일정협의"))return "일정 협의"
        // '행사 당일 시상'의 가운데 두 글자를 '일시' 표제로 읽지 않는다.
        if(role(context)==ScheduleRole.EVENT && compact.startsWith("행사당일시상"))return "시상"
        if(role(context)==ScheduleRole.ANNOUNCEMENT)Regex("^최종선정(?:일|발표)?").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.ANNOUNCEMENT)Regex("면접(?:대상)?자발표").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.SUBMISSION)Regex("(?:시나리오|과제)(?:접수|제출)(?:마감)?").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EVENT && compact.contains("봉사일시"))return "봉사 일시"
        if(role(context)==ScheduleRole.EVENT && compact.contains("개최및시상"))return "개최 및 시상"
        if(role(context)==ScheduleRole.APPLICATION)Regex("(?:전분야|분야별)접수").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EVENT)Regex("(?:중간|최종)공유회").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EDUCATION)Regex("(?:신입단원)?워크[숍샵]").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.ANNOUNCEMENT)Regex("(?:\\d+차)?(?:온라인|최종)심사발표|예선심사결과발표").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.NOTICE)Regex("(?:기업공모)?아이템공개").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.APPLICATION)Regex("참여기간|참가비납부").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EVENT && compact.contains("사전테스트"))return "사전 테스트"
        if(role(context)==ScheduleRole.EVENT)Regex("캠프(?:일정|기간)").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EVENT)Regex("(?:축제)?(?:부스|현장)운영").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.ANNOUNCEMENT)Regex("선발(?:결과)?발표").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EDUCATION && compact.contains("발대식및역량교육"))return "발대식 및 역량교육"
        if(role(context)==ScheduleRole.EVENT)Regex("(?:사전|사후)?콘텐츠제작(?:및|[·/])발행|축제현장운영").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.ANNOUNCEMENT)Regex("(?:본선|최종)?(?:참가|진출|선정)(?:팀|자)발표").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EDUCATION)Regex("^(?:온라인|오프라인)?(?:사전)?OT(?=$|[:：\\d])",RegexOption.IGNORE_CASE).find(compact)?.let { return it.value }
        registrationTier(compact)?.let { return it }
        if(role(context)==ScheduleRole.APPLICATION)Regex("지원(?:기간|기한|마감)").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.NOTICE)Regex("(?:교육)?자료(?:배포|제공)").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.REVIEW)Regex("(?:\\d+차)?(?:AI|Al)?스크리닝(?:[-·]운영진검토)?|운영진검토").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.EVENT && compact.contains("제출물준비"))return remaining.trim(' ',':','：','|','·','•','-').replace(Regex("\\s*(?:오전|오후)\\s*$"),"")
        if(role(context)==ScheduleRole.EVENT)Regex("(?:온라인|오프라인)?킥오프").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.REVIEW && compact.contains("예심"))return "예심"
        if(role(context)==ScheduleRole.EDUCATION && Regex("(?i)(?:O\\.?T\\.?|0\\.T\\.?)및사전준비회의").containsMatchIn(compact))return "OT 및 사전 준비회의"
        if(role(context)==ScheduleRole.EVENT && compact.startsWith("행사날짜"))return "행사 날짜"
        // 이미 읽은 짧은 단계 이름을 '교육/심사/결과 발표'로 뭉개지 않는다.
        // 날짜를 지운 뒤 설명이나 장소가 남은 긴 문장은 이 경로에 넣지 않는다.
        val printed=remaining.trim(' ',':','：','|','·','•','-').replace(Regex("\\s+"),"")
        if(role(context)==ScheduleRole.EVENT)exchangeLabel.find(compact)?.let { return it.groupValues[1] }
        if(role(context)==ScheduleRole.EDUCATION && compact.startsWith("안전교육"))return "안전교육"
        if(role(context)==ScheduleRole.EDUCATION && Regex("^OT(?:및|[&·/])MT").containsMatchIn(printed))return "OT및MT"
        val printedPattern=when(role(context)) {
            ScheduleRole.ANNOUNCEMENT->"(?:(?:\\d{1,2}차|예선|본선|최종)(?:진출(?:자|팀))?(?:결과|합격자?)?|수상작|합격자)발표"
            ScheduleRole.REVIEW->"(?:(?:아이디어|작품|논문|제안서|서류|예선|본선|최종)?심사기간|(?:아이디어|작품|논문|제안서)심사)"
            ScheduleRole.EDUCATION->"오리엔테이션|OT"
            ScheduleRole.SUBMISSION->"(?:제안서|기획서|과제|논문|작품|결과물|최종본)제출"
            else->null
        }
        printedPattern?.let { Regex("^(?:$it)(?![가-힣])").find(printed)?.let { found -> return found.value } }
        if(role(context)==ScheduleRole.APPLICATION)Regex("^(?:예선|본선|결선)(?:참가)?접수(?:기간)?").find(printed)?.let { return it.value }
        if(role(context)==ScheduleRole.APPLICATION && compact.startsWith("참가등록"))return "참가등록"
        if(role(context)==ScheduleRole.APPLICATION && compact.startsWith("질의접수"))return "질의접수"
        if(role(context)==ScheduleRole.NOTICE)Regex("^질의(?:응답|답변)").find(compact)?.let { return it.value }
        if(role(context)==ScheduleRole.APPLICATION && compact.startsWith("공모및접수"))return "공모 및 접수"
        if(role(context)==ScheduleRole.APPLICATION && compact.startsWith("전형접수"))return "전형 접수"
        val compound=Regex("본선발표(?:및|[·/])최종심사|발표평가(?:및|[·/])시상식|창업교육(?:및|[·/])오리엔테이션").find(compact)?.value
        if(compound!=null)return compound
        val semantic=when(role(context)) {
            ScheduleRole.ANNOUNCEMENT -> when {
                Regex("서류합격자발표(?:및과제제시)?").containsMatchIn(compact)->Regex("서류합격자발표(?:및과제제시)?").find(compact)!!.value
                Regex("서류(?:합격|평가|심사)(?:결과)?발표").containsMatchIn(compact)->Regex("서류(?:합격|평가|심사)(?:결과)?발표").find(compact)!!.value
                compact.contains("면접결과발표")->"면접 결과 발표"
                compact.contains("면접일정")->"면접일정 안내"
                compact.contains("본선진출발표")->"본선 진출 발표"
                else->"결과 발표"
            }
            ScheduleRole.REVIEW -> Regex("본심사(?:및시상식)?|발표심사(?:및시상식)?|(?:예선|본선|결선)?현장심사|(?:\\d+차)?서류심사|서류평가|서류검토|\\d+차심사|예선심사|본선심사|서면평가|발표평가|온라인투표|검증").find(compact)?.value ?: "심사"
            ScheduleRole.INTERVIEW -> "면접"
            ScheduleRole.EDUCATION -> {
                val stage=(Regex("\\d+차(?=(?:20\\d{2}|\\d{2})[./년]|\\d{1,2}[./월])").find(compact) ?: Regex("\\d+차").find(compact))?.value.orEmpty()
                val name=if(compact.contains("기술보호교육"))"기술보호 교육"else if(compact.startsWith("이론"))"이론 교육"else if(compact.startsWith("실습"))"실습 교육"else if(compact.contains("멘토링"))"멘토링"else if(compact.contains("발대식") && compact.contains("사전교육"))"발대식·사전교육"else if(compact.contains("사전교육"))"사전교육"else if(compact.contains("발대식"))"발대식"else "교육"
                listOf(stage,name).filter { it.isNotBlank() }.joinToString(" ")
            }
            ScheduleRole.SUBMISSION -> if(Regex("(?:본선|결선)(?:제안서|기획서|계획서)").containsMatchIn(compact))Regex("(?:본선|결선)(?:제안서|기획서|계획서)").find(compact)!!.value else if(compact.contains("작품접수"))"작품접수"else if(compact.contains("결과제출"))"결과 제출"else "서류 제출"
            ScheduleRole.NOTICE -> when { Regex("(?:홈페이지|웹페이지|사이트).*?(?:오픈|개설)").containsMatchIn(compact)->"홈페이지 오픈";compact.contains("문제제시")->"문제제시";compact.contains("세부안내")->"세부안내";compact.contains("세부일정안내")->"세부일정 안내";compact.contains("공고기간")->"공고 기간";else->"공고" }
            ScheduleRole.APPLICATION -> if(compact.contains("환불") && compact.contains("신청"))"환불 신청"else if(compact.contains("추가모집"))"추가모집기간"else if(compact.contains("연장"))"연장 접수 기간"else Regex("시즌\\d+접수|참가신청서접수|참가신청서|작품접수일정|참가접수|서류접수|공모기간|응모기간|접수기간|신청기간|모집기간|모집일자|모집시작|접수마감|신청마감|모집마감|접수").find(compact)?.value ?: "접수 기간"
            ScheduleRole.EVENT -> when {
                compact.startsWith("온라인행사")->"온라인 행사"
                compact.startsWith("오프라인행사")->"오프라인 행사"
                Regex("최종발표(?:및|[·/])시상(?:식)?").containsMatchIn(compact)->Regex("최종발표(?:및|[·/])시상(?:식)?").find(compact)!!.value
                compact.contains("수료증발급")->"수료증 발급"
                Regex("(?:최종)?PT(?:발표)?(?:및|[·/])시상",RegexOption.IGNORE_CASE).containsMatchIn(compact)->Regex("(?:최종)?PT(?:발표)?(?:및|[·/])시상",RegexOption.IGNORE_CASE).find(compact)!!.value
                Regex("(?:본선|결선)(?:및|[·/])시상식").containsMatchIn(compact)->Regex("(?:본선|결선)(?:및|[·/])시상식").find(compact)!!.value
                compact.contains("시상일자")->"시상일자"
                compact.startsWith("시상일정")->"시상일정"
                compact.contains("본선일시")->"본선일시"
                compact.contains("운영일시")->"운영일시"
                compact.contains("수여식")->"수여식"
                compact.contains("수료식")->"수료식"
                compact.contains("해단식")->"해단식"
                compact.contains("중간모임")->"중간 모임"
                Regex("일경험(?:일정|기간)").containsMatchIn(compact)->"일경험 일정"
                payoutHeading(remaining)->remaining.trim(' ','•','·')
                compact.contains("수료증및혜택지급")->"수료증 및 혜택 지급"
                Regex("파견(?:기간|일정)").containsMatchIn(compact)->Regex("파견(?:기간|일정)").find(compact)!!.value
                Regex("\\d+박\\d+일").containsMatchIn(compact)->"여행"
                Regex("DAY\\d+",RegexOption.IGNORE_CASE).containsMatchIn(compact)->Regex("DAY\\d+",RegexOption.IGNORE_CASE).find(compact)!!.value
                compact.contains("전시기간")->"전시 기간"
                compact.startsWith("전시")->"전시"
                compact.contains("작품반출")->"작품 반출"
                compact.contains("영화제상영")->"영화제 상영"
                compact.contains("본선준비")->"본선 준비"
                Regex("^프로젝트(?=20\\d{2}|\\d{2}년|$)").containsMatchIn(compact)->"프로젝트"
                Regex("PT발표",RegexOption.IGNORE_CASE).containsMatchIn(compact)->"PT 발표"
                compact.contains("대회기간") || compact.contains("대회진행")->"대회 기간"
                Regex("\\d+강(?:및\\d+강)?").containsMatchIn(compact)->Regex("\\d+강(?:및\\d+강)?").find(compact)!!.value
                compact.contains("입장마감")->"입장 마감"
                compact.contains("고도화일정")->Regex("[가-힣]{2,12}\\s*고도화(?:\\s*일정)?").find(context)?.value ?: "고도화 일정"
                Regex("^DATE(?:TIME)?(?:[:：]|20\\d{2})",RegexOption.IGNORE_CASE).containsMatchIn(compact)->"일시"
                Regex("BOOTCAMP",RegexOption.IGNORE_CASE).containsMatchIn(compact)->"부트캠프"
                Regex("(?:기조|특별)강연\\d+").containsMatchIn(compact)->Regex("(?:기조|특별)강연\\d+").find(compact)!!.value
                compact.contains("운영지원")->"운영지원"
                compact.contains("플로깅")->"플로깅"
                compact.contains("시상식")->"시상식"
                compact.contains("현장설명회")->"현장설명회"
                compact.contains("설명회")->"설명회"
                compact.contains("서포터즈")->"서포터즈 활동"
                compact.contains("활동기간")->"활동 기간"
                Regex("^[•·]?활동[:：]").containsMatchIn(compact)->"활동 기간"
                Regex("\\d+회활동").containsMatchIn(compact)->"활동 기간"
                compact.contains("프로그램기간")->"프로그램 기간"
                compact.contains("프로젝트수행기간")->"프로젝트 수행 기간"
                compact.contains("프로젝트기간")->"프로젝트 기간"
                compact.contains("첫정기회의")->"첫 정기회의"
                compact.contains("첫모임")->"첫 모임"
                Regex("\\d+차선발").containsMatchIn(compact)->Regex("\\d+차선발").find(compact)!!.value
                compact.contains("정기회의")->"정기회의"
                compact.contains("문제발표및과제해결")->"문제 발표 및 과제 해결"
                compact.contains("팀빌딩")->"팀빌딩"
                compact.contains("한글주간")->"한글 주간"
                compact.contains("한마당")->"한글 한마당"
                compact.contains("온라인전시")->"온라인 전시"
                compact.contains("경품지급")->"경품 지급"
                compact.contains("활동일시")->"활동일시"
                compact.contains("활동일자")->"활동일자"
                compact.contains("제작일정")->"제작일정"
                compact.contains("입주기간")->"입주기간"
                compact.contains("행사일정")->"행사 일정"
                compact.contains("팝업일시")->"팝업일시"
                compact.contains("행사일시")->"행사일시"
                compact.contains("일시")->"일시"
                compact.contains("일자")->"일자"
                compact.contains("결선")->"최종결선"
                compact.contains("본선프로젝트")->"본선 프로젝트"
                compact.contains("본선")->"본선"
                compact.contains("예선")->"예선"
                compact.contains("시상")->"시상"
                compact.contains("날짜")->"날짜"
                compact.contains("탐방일정")->"탐방일정"
                compact.contains("집결시간")->"집결"
                compact.contains("토크콘서트") && fallback.contains("토크콘서트")->fallback
                compact.contains("박람회") && fallback.contains("박람회")->fallback
                else->null
            }
            else -> null
        }
        if(semantic!=null)return semantic
        if(role(context)==ScheduleRole.EVENT && remaining.trim() in setOf("서밋","포럼") && fallback.contains(remaining.trim()))return fallback
        val cleaned = remaining.replace(Regex("[\\[\\]{}()|•●·:*]"), " ")
            .replace(Regex("\\b(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\\b",RegexOption.IGNORE_CASE)," ")
            .replace(Regex("(?:까지|부터|예정|개별\\s*연락|[월화수목금토일]요일|[월화수목금토일]\\))"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', '.', '-', '~')
        // '까지', 깨진 요일, 시각 잔여물은 일정 이름이 아니다.
        if (cleaned.count { it in '가'..'힣' || it.isLetter() } >= 2 && !cleaned.matches(Regex("[\\d\\s.~-]+"))) return cleaned.take(80)
        return when (role(context)) {
            ScheduleRole.APPLICATION -> "접수 기간"
            ScheduleRole.SUBMISSION -> "서류 제출"
            ScheduleRole.ANNOUNCEMENT -> "결과 발표"
            ScheduleRole.REVIEW -> "심사"
            ScheduleRole.INTERVIEW -> "면접"
            ScheduleRole.EDUCATION -> "사전교육"
            ScheduleRole.NOTICE -> "공고"
            else -> fallback.ifBlank { "일정" }
        }
    }
}
