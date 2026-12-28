package town.amrita.timetable.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.math.roundToInt

object PdfOcrExtractor {

  private const val TARGET_RENDER_WIDTH_PX = 2200f
  private const val MAX_RENDER_HEIGHT_PX = 3200f

  fun recognizePage(
    context: Context,
    pdfBytes: ByteArray,
    pageIndex: Int,
    pageWidthPt: Float,
    pageHeightPt: Float
  ): List<PdfTextSpan> {
    val tempFile = File.createTempFile("ocr_pdf_", ".pdf", context.cacheDir)
    return try {
      tempFile.writeBytes(pdfBytes)
      ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          if (pageIndex !in 0 until renderer.pageCount) return emptyList()
          renderer.openPage(pageIndex).use { page ->
            val srcW = page.width.coerceAtLeast(1).toFloat()
            val srcH = page.height.coerceAtLeast(1).toFloat()
            val widthScale = TARGET_RENDER_WIDTH_PX / srcW
            val heightScale = MAX_RENDER_HEIGHT_PX / srcH
            val scale = minOf(widthScale, heightScale).coerceIn(1.0f, 3.5f)

            val bmpW = (srcW * scale).roundToInt().coerceAtLeast(1)
            val bmpH = (srcH * scale).roundToInt().coerceAtLeast(1)

            val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
              Canvas(bitmap).drawColor(Color.WHITE)
              page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

              val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
              val visionText = try {
                Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
              } finally {
                recognizer.close()
              }

              val xFactor = pageWidthPt / bmpW.toFloat()
              val yFactor = pageHeightPt / bmpH.toFloat()
              convertVisionTextToSpans(visionText, xFactor, yFactor)
            } finally {
              bitmap.recycle()
            }
          }
        }
      }
    } finally {
      tempFile.delete()
    }
  }

  internal fun convertVisionTextToSpans(
    visionText: Text,
    xFactor: Float,
    yFactor: Float
  ): List<PdfTextSpan> {
    val spans = mutableListOf<PdfTextSpan>()
    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val box = line.boundingBox ?: continue
        val clean = line.text.trim()
        if (clean.isEmpty()) continue
        val left = box.left * xFactor
        val top = box.top * yFactor
        val right = box.right * xFactor
        val bottom = box.bottom * yFactor
        val heightPt = (bottom - top).coerceAtLeast(4f)
        spans.add(
          PdfTextSpan(
            text = clean,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            fontSize = (heightPt * 0.85f).coerceAtLeast(6f),
            isVertical = false
          )
        )
      }
    }
    return spans
  }
}
