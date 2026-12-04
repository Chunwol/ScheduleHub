package com.moa.schedulehub

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.databinding.ActivityPdfViewBinding
import com.moa.schedulehub.feature.schedule.workspace.DocumentOpener
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class PdfViewActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPdfViewBinding
    private val pdfThread = Executors.newSingleThreadExecutor()
    private val pdfDispatcher = pdfThread.asCoroutineDispatcher()
    private var descriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfViewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        padForSystemBars()
        binding.btnBack.setOnClickListener { finish() }
        binding.textTitle.text = intent.getStringExtra(EXTRA_TITLE) ?: "PDF"

        val uri = intent.getStringExtra(EXTRA_URI).orEmpty()
        lifecycleScope.launch {
            val sizes = withContext(pdfDispatcher) {
                runCatching {
                    val file = DocumentOpener.ownedFile(this@PdfViewActivity, uri).getOrThrow()
                    val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    descriptor = fd
                    val pdf = PdfRenderer(fd)
                    renderer = pdf
                    (0 until pdf.pageCount).map { index -> pdf.openPage(index).use { it.width to it.height } }
                }
            }.getOrNull()
            if (sizes.isNullOrEmpty()) {
                openOutside(uri)
                return@launch
            }
            binding.textPages.text = "${sizes.size}쪽"
            binding.recyclerPages.layoutManager = LinearLayoutManager(this@PdfViewActivity)
            binding.recyclerPages.adapter = PageAdapter(sizes)
        }
    }

    private fun openOutside(uri: String) {
        DocumentOpener.openIntent(this, uri, "application/pdf")
            .mapCatching { startActivity(it) }
            .onFailure { Toast.makeText(this, "PDF를 열 수 없습니다.", Toast.LENGTH_SHORT).show() }
        finish()
    }

    private suspend fun render(index: Int, width: Int): Bitmap? = withContext(pdfDispatcher) {
        val pdf = renderer ?: return@withContext null
        runCatching {
            pdf.openPage(index).use { page ->
                val height = (width.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }.getOrNull()
    }

    override fun onDestroy() {
        super.onDestroy()
        pdfThread.execute {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
            renderer = null
            descriptor = null
        }
        pdfThread.shutdown()
    }

    private inner class PageAdapter(private val sizes: List<Pair<Int, Int>>) : RecyclerView.Adapter<PageAdapter.Holder>() {
        inner class Holder(val image: ImageView) : RecyclerView.ViewHolder(image) {
            var job: Job? = null
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_pdf_page, parent, false) as ImageView)

        override fun getItemCount() = sizes.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val list = binding.recyclerPages
            val width = (list.width - list.paddingLeft - list.paddingRight).takeIf { it > 0 }
                ?: (resources.displayMetrics.widthPixels - list.paddingLeft - list.paddingRight)
            val (pageWidth, pageHeight) = sizes[position]
            holder.image.layoutParams = holder.image.layoutParams.apply {
                height = (width.toLong() * pageHeight / pageWidth.coerceAtLeast(1)).toInt()
            }
            holder.image.setImageDrawable(null)
            holder.job?.cancel()
            holder.job = lifecycleScope.launch {
                val bitmap = render(position, width.coerceAtMost(MAX_RENDER_WIDTH)) ?: return@launch
                if (holder.bindingAdapterPosition == position) holder.image.setImageBitmap(bitmap)
            }
        }

        override fun onViewRecycled(holder: Holder) {
            holder.job?.cancel()
            holder.image.setImageDrawable(null)
        }
    }

    companion object {
        const val EXTRA_URI = "com.moa.schedulehub.EXTRA_PDF_URI"
        const val EXTRA_TITLE = "com.moa.schedulehub.EXTRA_PDF_TITLE"
        private const val MAX_RENDER_WIDTH = 1400

        fun isPdf(mime: String?, uri: String) =
            mime == "application/pdf" || uri.substringBefore('?').endsWith(".pdf", ignoreCase = true)
    }
}
