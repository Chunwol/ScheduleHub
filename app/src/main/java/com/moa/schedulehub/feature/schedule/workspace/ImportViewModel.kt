package com.moa.schedulehub.feature.schedule.workspace

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.createWorkspaceRepository
import com.moa.schedulehub.core.document.DocumentImporter
import com.moa.schedulehub.core.document.ImportedDocument
import com.moa.schedulehub.core.llm.ActivityEventExtractor
import com.moa.schedulehub.core.llm.ActivityExtractor
import com.moa.schedulehub.core.llm.CategoryGuesser
import com.moa.schedulehub.core.llm.OcrFieldCorrector
import com.moa.schedulehub.core.model.*
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.ReminderOptions
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.feature.capture.CaptureEntryPoint
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

data class ImportRow(val event: ScheduleEvent, val selected: Boolean = true, val edited: Boolean = false)
enum class Destination { NEW, EXISTING, STANDALONE }
enum class AiOutcome { COMPLETE, DRAFT_ONLY, SKIPPED }
data class ImportState(
    val stage: Int=0, val working: Boolean=false, val refining: Boolean=false, val saving: Boolean=false,
    val sourceUri: String?=null, val input: String="", val raw: String="", val title: String="",val summary: String="",val link: String?=null,
    val activityTitle: String="",val category: Category=Category.ETC,val destination: Destination=Destination.NEW,val activityId: Long?=null,
    val titleEdited: Boolean=false, val activityTitleEdited: Boolean=false,
    val rows: List<ImportRow> = emptyList(),val workspace: Workspace=Workspace(),val error: String?=null,val notice: String?=null,
    val saved: Boolean=false,
    val document: ImportedDocument?=null, val progress: String?=null,
    val processingStartedAt: Long=0,
    val aiOutcome: AiOutcome?=null,
)

class ImportViewModel(app: Application): AndroidViewModel(app) {
    private val entry=app as CaptureEntryPoint
    private val repo=createWorkspaceRepository(app)
    private val mutable=MutableStateFlow(ImportState())
    val state=mutable.asStateFlow()
    private var job: Job?=null
    @Volatile private var generation=0
    private val documents=DocumentImporter(app)
    init {viewModelScope.launch {repo.observe().collect {data->mutable.update{it.copy(workspace=data)}}}}
    fun destination(value: Destination,id: Long?=null){mutable.update{it.copy(destination=value,activityId=id,error=null,
        rows=if(value!=it.destination||id!=it.activityId)it.rows.map{row->row.copy(event=row.event.copy(id=0))}else it.rows)}}
    fun activityName(value: String){mutable.update{ImportDraftNames.activityEdited(it,value)}}
    fun activityCategory(value: Category){mutable.update{it.copy(category=value)}}
    fun input(value: String){mutable.update{it.copy(input=value)}}
    fun sourceTitle(value: String){mutable.update{ImportDraftNames.sourceEdited(it,value)}}
    fun setImage(uri: Uri){job?.cancel();generation++;mutable.update{ImportDraftNames.newSource(it).copy(sourceUri=uri.toString(),document=null,working=false,refining=false,aiOutcome=null,notice=null,progress=null,raw="",summary="",rows=emptyList(),stage=0,error=null)}}
    fun clearImage(){job?.cancel();generation++;mutable.update{ImportDraftNames.newSource(it).copy(sourceUri=null,document=null,working=false,refining=false,aiOutcome=null,notice=null,raw="",summary="",rows=emptyList(),stage=0,error=null,progress=null)}}
    fun attach(uri:Uri) {
        job?.cancel();val ticket=++generation
        job=viewModelScope.launch {
            mutable.update{ImportDraftNames.newSource(it).copy(working=true,refining=false,aiOutcome=null,notice=null,error=null,progress="원본 파일을 보관하는 중…",processingStartedAt=SystemClock.elapsedRealtime())}
            try {
                val document=documents.copy(uri)
                if(ticket==generation)mutable.update{it.copy(document=document,sourceUri=null,input="",raw="",summary="",rows=emptyList(),stage=0,working=false,progress=null,title=document.name)}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(ticket==generation)mutable.update{it.copy(working=false,progress=null,error=e.message ?: "첨부하지 못했어요")}}
        }
    }
    fun keepDocument(){job?.cancel();generation++;mutable.update{it.copy(stage=1,working=false,refining=false,aiOutcome=null,progress=null,error=null,title=it.document?.name ?: it.title,notice="원본 파일을 보관합니다. 필요한 일정은 직접 추가할 수 있어요.")}}
    fun revise(row: Int,event: ScheduleEvent){mutable.update{it.copy(rows=it.rows.mapIndexed{i,value->if(i==row)value.copy(event=event,edited=true)else value})}}
    fun select(row: Int){mutable.update{it.copy(rows=it.rows.mapIndexed{i,value->if(i==row)value.copy(selected=!value.selected,edited=true)else value})}}
    fun replace(row: Int,id: Long?){mutable.update{it.copy(rows=it.rows.mapIndexed{i,value->if(i==row)value.copy(event=value.event.copy(id=id ?: 0),edited=true)else value})}}
    fun add(event: ScheduleEvent){mutable.update{it.copy(rows=it.rows+ImportRow(event,edited=true))}}
    fun manual(){job?.cancel();generation++;mutable.update{it.copy(stage=1,working=false,refining=false,aiOutcome=null,progress=null,notice=null,title="직접 입력한 일정",raw="",destination=if(it.activityId!=null)Destination.EXISTING else Destination.STANDALONE)}}
    fun back(){job?.cancel();generation++;mutable.update{it.copy(stage=0,working=false,refining=false)}}
    fun stopRefining(){
        if(!state.value.refining)return
        generation++;job?.cancel()
        mutable.update{it.copy(refining=false,progress=null,aiOutcome=AiOutcome.SKIPPED,notice="AI 결과를 기다리지 않고 초안을 유지해요. 수정한 내용도 그대로 남아 있어요.")}
    }

    fun analyze() {
        val initial=state.value
        if(initial.working || initial.saving)return
        if(initial.sourceUri==null && initial.document==null && initial.input.isBlank()){mutable.update{it.copy(error="사진, 파일 또는 텍스트를 추가해 주세요")};return}
        job?.cancel();val ticket=++generation
        job=viewModelScope.launch {
            mutable.update{it.copy(working=true,refining=false,aiOutcome=null,error=null,notice=null,progress="원문에서 글자를 읽고 있어요",processingStartedAt=SystemClock.elapsedRealtime())}
            try {
                val uri=initial.sourceUri?.let(Uri::parse)?.let{source->
                    val stored=entry.imageStore.persist(source)
                    require(stored.scheme=="file" && stored.path?.contains("/posters/")==true){"사진을 보관할 저장 공간이 부족해요. 공간을 확보한 뒤 다시 시도해 주세요."}
                    stored
                }
                val documentText=initial.document?.let{doc->documents.read(doc,entry.textRecognizer::recognize){label->if(ticket==generation)mutable.update{it.copy(progress=label)}}}

                val recognitionUri=initial.sourceUri?.let(Uri::parse)
                val recognized=if(documentText!=null)RecognizedText.ofPlainText(documentText.text)else if(recognitionUri!=null)entry.textRecognizer.recognize(recognitionUri).getOrElse{RecognizedText.ofPlainText("")}else RecognizedText.ofPlainText(initial.input)
                if(ticket==generation)mutable.update{it.copy(progress="날짜와 바로가기를 찾아 초안을 만들고 있어요")}
                val extracted=withContext(Dispatchers.Default){ActivityExtractor.quick(recognized)}
                val fieldCorrector=OcrFieldCorrector(recognized)
                val quick=fieldCorrector.activity(extracted)
                val link=if(recognitionUri!=null)entry.linkFinder.find(recognitionUri,recognized.text)else entry.linkFinder.findInText(recognized.text)
                if(ticket!=generation)return@launch
                fun schedule(e: ExtractedEvent,fallbackMemo: String?=null)=ScheduleEvent(title=e.title.orEmpty().ifBlank{"일정"},startAt=e.startAt,endAt=e.endAt,place=e.place,category=e.category,link=link,memo=(fallbackMemo?.takeIf{it.isNotBlank()} ?: e.summary?.takeIf{it.isNotBlank()}),
                    timeSpecified=e.timeSpecified ?: recognized.lines.any{line->e.startAt?.toLocalDate() in com.moa.schedulehub.core.llm.KoreanDateParser.mentionedDates(line.text) && ActivityExtractor.hasTime(line.text)})
                mutable.update{ImportDraftNames.automatic(it,quick.title).copy(stage=1,working=false,refining=recognized.text.isNotBlank(),sourceUri=uri?.toString(),raw=recognized.sourceTexts.distinct().takeIf{it.size>1}?.joinToString("\n\n--- 다른 인식기의 원문 ---\n\n") ?: recognized.text,
                    progress=null,category=if(it.category==Category.ETC)CategoryGuesser.guess(recognized.text)else it.category,
                    rows=if(recognized.isEmpty)emptyList()else quick.events.sortedBy{it.startAt ?: java.time.LocalDateTime.MAX}.map{e->ImportRow(schedule(e),selected=!e.needsReview)},link=link,
                    notice=documentText?.notice ?: if(recognized.isEmpty)"읽힌 글자가 없어도 원본 자료를 저장하거나 일정을 직접 입력할 수 있어요." else if(quick.events.any{it.needsReview})"원문에 선택일 또는 미확정 일정이 있어 선택을 비워 두었어요. 날짜를 확인해 선택해 주세요." else "원문과 날짜를 확인해 주세요. 지금 수정하거나 저장할 수 있어요.")}
                if(recognized.isEmpty)return@launch
                val engine=entry.smartExtractor as? ActivityEventExtractor
                val posterBytes=uri?.path?.let{java.io.File(it)}?.takeIf{it.isFile}?.readBytes()
                val smart=engine?.extractActivity(recognized,onProgress={label->
                    if(ticket==generation)mutable.update{it.copy(progress=label)}
                },image=posterBytes)
                val smartError=smart?.exceptionOrNull()?.message
                val smartValue=smart?.getOrNull()
                if(ticket!=generation)return@launch
                if(smartValue!=null && smartValue.events.isNotEmpty()) {

                    val combined=ActivityExtractor.merge(extracted,smartValue,recognized,LocalDate.now())
                    val merged=if(smartValue.summaryTrusted)combined else fieldCorrector.activity(combined)
                    mutable.update{current->ImportDraftNames.automatic(current,merged.title).copy(refining=false,progress=null,aiOutcome=AiOutcome.COMPLETE,summary=merged.summary,
                        rows=merged.events.sortedBy{it.startAt ?: java.time.LocalDateTime.MAX}.mapIndexed{i,e->
                        val existing=if(i<quick.events.size)current.rows.getOrNull(i)else null
                        if(existing?.edited==true)existing else ImportRow(schedule(e,merged.summary),existing?.selected?.takeUnless{smartValue.summaryTrusted} ?: !e.needsReview)
                    }+current.rows.drop(quick.events.size).filter{it.edited},notice=documentText?.notice ?: "정리가 끝났어요. 원문을 확인한 뒤 저장해 주세요.")}
                } else mutable.update{it.copy(refining=false,progress=null,aiOutcome=AiOutcome.DRAFT_ONLY,notice=documentText?.notice ?: (if(smart!=null && smartError==null)"AI가 이 자료에서 날짜가 있는 일정을 찾지 못했어요. 일정은 직접 추가해 주세요." else "AI 보완을 완료하지 못해 읽어낸 초안을 유지했어요. 원문과 함께 확인하고 저장할 수 있어요."+(smartError?.let{"  (사유: "+it.take(120)+")"}.orEmpty())))}
            } catch(e: TimeoutCancellationException){if(ticket==generation)mutable.update{it.copy(working=false,refining=false,progress=null,aiOutcome=AiOutcome.DRAFT_ONLY,notice="AI 정리가 오래 걸려 읽어낸 초안을 유지했어요. 직접 확인하고 저장할 수 있어요.")}}
            catch(e: CancellationException){throw e}
            catch(e: Exception){if(ticket==generation)mutable.update{it.copy(working=false,refining=false,progress=null,aiOutcome=AiOutcome.DRAFT_ONLY,error=e.message ?: "자료를 정리하지 못했어요. 원본과 초안을 확인해 주세요")}}
        }
    }
    fun save(extraSources: List<ActivitySource> = emptyList()) {
        val current=state.value
        if(current.saving || current.working)return
        val activity=when(current.destination){
            Destination.STANDALONE->null
            Destination.NEW->ActivityFolder(title=current.activityTitle.trim(),category=current.category)
            Destination.EXISTING->current.workspace.activities.firstOrNull{it.id==current.activityId}
        }
        if(current.destination==Destination.NEW && activity?.title.isNullOrBlank()){mutable.update{it.copy(error="활동 이름을 입력해 주세요")};return}
        if(current.destination==Destination.EXISTING && activity==null){mutable.update{it.copy(error="자료를 넣을 활동을 선택해 주세요")};return}
        job?.cancel();generation++
        mutable.update{it.copy(saving=true,refining=false,error=null)}
        viewModelScope.launch {
            try {
                val snapshot=repo.snapshot()
                val candidates=current.rows.filter{it.selected}.map{it.event}

                val events=candidates.distinctBy{Triple(it.title,it.startAt,it.endAt)}.filter { e ->
                    e.id!=0L || snapshot.events.none{it.activityId==activity?.id && it.title==e.title && it.startAt==e.startAt && it.endAt==e.endAt}
                }
                val savedId=repo.saveImport(activity,ActivitySource(title=current.title.ifBlank{"추가한 자료"},imageUri=current.sourceUri,text=current.raw,
                    summary=current.summary,link=current.link,attachmentUri=current.document?.uri,attachmentName=current.document?.name,attachmentMime=current.document?.mime),events)

                val target=activity?.copy(id=savedId ?: activity.id)
                if(target!=null && target.id!=0L) extraSources.forEach{repo.saveImport(target,it,emptyList())}
                mutable.update{it.copy(saving=false,saved=true)}
            }catch(e: CancellationException){throw e}
            catch(e: Exception){mutable.update{it.copy(saving=false,error=e.message ?: "저장하지 못했어요")}}
        }
    }
    fun saveState(out: Bundle) {
        val s=state.value
        out.putString("import",JSONObject().apply{
            put("stage",s.stage);put("uri",s.sourceUri);put("input",s.input);put("raw",s.raw);put("title",s.title);put("summary",s.summary);put("link",s.link)
            put("activityTitle",s.activityTitle);put("category",s.category.name);put("destination",s.destination.name);put("activityId",s.activityId)
            put("titleEdited",s.titleEdited);put("activityTitleEdited",s.activityTitleEdited)
            put("documentUri",s.document?.uri);put("documentName",s.document?.name);put("documentMime",s.document?.mime)
            put("rows",JSONArray().apply{s.rows.forEach{row->put(ImportRowState.write(row))}})
        }.toString())
    }
    fun restore(bundle: Bundle) {
        if(state.value.raw.isNotBlank() || state.value.rows.isNotEmpty() || state.value.working)return
        runCatching { val obj=JSONObject(bundle.getString("import") ?: return)
            fun str(key: String)=obj.optString(key).takeUnless{it.isBlank()||it=="null"}
            val rows=obj.optJSONArray("rows") ?: JSONArray()
            mutable.update{it.copy(stage=obj.optInt("stage"),document=str("documentUri")?.let{uri->ImportedDocument(uri,str("documentName") ?: "첨부 파일",str("documentMime") ?: "application/octet-stream")},sourceUri=str("uri"),input=str("input").orEmpty(),raw=str("raw").orEmpty(),title=str("title").orEmpty(),summary=str("summary").orEmpty(),link=str("link"),
                activityTitle=str("activityTitle").orEmpty(),category=Category.parse(str("category")) ?: Category.ETC,destination=Destination.valueOf(str("destination") ?: "NEW"),activityId=obj.optLong("activityId").takeIf{n->n!=0L},
                titleEdited=obj.optBoolean("titleEdited",!str("title").isNullOrBlank()),activityTitleEdited=obj.optBoolean("activityTitleEdited",!str("activityTitle").isNullOrBlank()),
                rows=(0 until rows.length()).map{i->ImportRowState.read(rows.getJSONObject(i))})}
        }.onFailure{mutable.update{it.copy(error="작성하던 자료를 복원하지 못했어요. 다시 추가해 주세요")}}
    }
}

internal object ImportDraftNames {
    fun automatic(state: ImportState, extractedTitle: String): ImportState {
        val suggested = extractedTitle.ifBlank { state.document?.name ?: "추가한 자료" }
        val title = if (state.titleEdited) state.title else state.document?.name ?: suggested
        val activityTitle = when {
            state.activityTitleEdited -> state.activityTitle
            state.titleEdited && state.document == null && state.destination == Destination.NEW -> title
            else -> suggested
        }
        return state.copy(title = title, activityTitle = activityTitle)
    }

    fun sourceEdited(state: ImportState, value: String): ImportState {
        if (value == state.title) return state
        return state.copy(title = value, titleEdited = true,
            activityTitle = if (state.destination == Destination.NEW && !state.activityTitleEdited && state.document == null)
                value else state.activityTitle)
    }

    fun activityEdited(state: ImportState, value: String): ImportState =
        if (value == state.activityTitle) state else state.copy(activityTitle = value, activityTitleEdited = true)

    fun newSource(state: ImportState): ImportState = state.copy(
        title = "", titleEdited = false,
        activityTitle = if (state.activityTitleEdited) state.activityTitle else "",
    )
}

internal object ImportRowState {
    fun write(row: ImportRow) = JSONObject().apply {
        val event = row.event
        put("id", event.id)
        put("title", event.title)
        put("start", event.startAt?.toString())
        put("end", event.endAt?.toString())
        put("timed", event.timeSpecified)
        put("endTimed", event.endTimeSpecified)
        put("category", event.category.name)
        put("place", event.place)
        put("memo", event.memo)
        put("link", event.link)
        put("activityId", event.activityId)
        put("sourceId", event.sourceId)
        put("created", event.createdAt.toString())
        put("completed", event.completedAt?.toString())
        put("imageUri", event.imageUri)
        put("sourceText", event.sourceText)
        put("reminders", JSONArray(event.reminders))
        put("selected", row.selected)
    }

    fun read(row: JSONObject): ImportRow {
        fun text(key: String) = row.optString(key).takeUnless { it.isBlank() || it == "null" }
        val event = ScheduleEvent(
            id = row.optLong("id"), title = row.optString("title"),
            startAt = text("start")?.let(LocalDateTime::parse),
            endAt = text("end")?.let(LocalDateTime::parse),
            category = Category.parse(text("category")) ?: Category.ETC,
            place = text("place"), memo = text("memo"), link = text("link"),
            activityId = text("activityId")?.toLong(), sourceId = text("sourceId")?.toLong(),
            createdAt = text("created")?.let(LocalDateTime::parse) ?: LocalDateTime.now(),
            completedAt = text("completed")?.let(LocalDateTime::parse),
            imageUri = text("imageUri"), sourceText = text("sourceText"),
        )
        val reminders = row.optJSONArray("reminders")?.let { values ->
            ReminderOptions.normalize((0 until values.length()).map { values.getInt(it) })
        } ?: ScheduleEvent.DEFAULT_REMINDERS
        return ImportRow(event.copy(
            timeSpecified = row.optBoolean("timed", event.timeSpecified),
            endTimeSpecified = row.optBoolean("endTimed", event.endTimeSpecified),
            reminders = reminders,
        ), selected = row.optBoolean("selected", true), edited = true)
    }
}
