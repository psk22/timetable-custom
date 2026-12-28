package town.amrita.timetable.pdf

import android.content.Context
import android.graphics.Path
import android.graphics.PointF
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.Writer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object PdfGeometryExtractor {
  private const val MIN_EMBEDDED_SPANS_BEFORE_OCR = 10
  private val pdfBoxInitialized = AtomicBoolean(false)

  fun init(context: Context?) {
    if (context != null && pdfBoxInitialized.compareAndSet(false, true)) {
      PDFBoxResourceLoader.init(context.applicationContext)
    }
  }

  fun extractPages(inputStream: InputStream, context: Context? = null): List<PdfPageData> {
    return extractPagesFromBytes(inputStream.readBytes(), context)
  }

  fun extractPagesFromBytes(
    pdfBytes: ByteArray,
    context: Context? = null,
    ocrProvider: ((pageIndex: Int, widthPt: Float, heightPt: Float) -> List<PdfTextSpan>)? = null
  ): List<PdfPageData> {
    init(context)
    val extracted = PDDocument.load(ByteArrayInputStream(pdfBytes)).use { document ->
      if (document.numberOfPages <= 0) {
        throw IllegalArgumentException("PDF has no pages")
      }
      (0 until document.numberOfPages).map { pageIndex ->
        extractPage(document, pageIndex)
      }
    }

    return extracted.map { page ->
      if (page.textSpans.size >= MIN_EMBEDDED_SPANS_BEFORE_OCR) {
        page
      } else {
        val ocrSpans = runCatching {
          when {
            ocrProvider != null -> ocrProvider(page.pageIndex, page.width, page.height)
            context != null -> PdfOcrExtractor.recognizePage(
              context = context,
              pdfBytes = pdfBytes,
              pageIndex = page.pageIndex,
              pageWidthPt = page.width,
              pageHeightPt = page.height
            )
            else -> emptyList()
          }
        }.getOrDefault(emptyList())

        if (ocrSpans.size > page.textSpans.size) {
          page.copy(textSpans = ocrSpans, usedOcr = true)
        } else {
          page
        }
      }
    }
  }

  private fun extractPage(document: PDDocument, pageIndex: Int): PdfPageData {
    val page = document.getPage(pageIndex)
    val cropBox = page.cropBox ?: page.mediaBox
    val rotation = ((page.rotation % 360) + 360) % 360
    val pageWidth = if (rotation == 90 || rotation == 270) cropBox.height else cropBox.width
    val pageHeight = if (rotation == 90 || rotation == 270) cropBox.width else cropBox.height

    val vectorCollector = VectorCollector(page, cropBox, rotation, pageWidth, pageHeight)
    vectorCollector.processPage(page)

    val rectVerticalEdges = vectorCollector.rects
      .filter { it.width < pageWidth * 0.8f }
      .flatMap { rect ->
        listOf(
          PdfLineSegment(rect.left, rect.top, rect.left, rect.bottom),
          PdfLineSegment(rect.right, rect.top, rect.right, rect.bottom)
        )
      }
    val verticalDividers = vectorCollector.lines.filter { it.isVertical } + rectVerticalEdges

    val glyphs = mutableListOf<TextPosition>()
    val stripper = object : PDFTextStripper() {
      init {
        sortByPosition = false
        startPage = pageIndex + 1
        endPage = pageIndex + 1
      }

      override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
        if (textPositions != null) {
          for (tp in textPositions) {
            if (!tp.unicode.isNullOrEmpty()) {
              glyphs.add(tp)
            }
          }
        }
      }
    }
    stripper.writeText(document, NoOpWriter)

    val textSpans = groupGlyphsIntoSpans(glyphs, verticalDividers, rotation)

    return PdfPageData(
      pageIndex = pageIndex,
      width = pageWidth,
      height = pageHeight,
      textSpans = textSpans,
      lines = vectorCollector.lines,
      rects = vectorCollector.rects
    )
  }

  private fun groupGlyphsIntoSpans(
    glyphs: List<TextPosition>,
    verticalDividers: List<PdfLineSegment>,
    pageRotation: Int
  ): List<PdfTextSpan> {
    if (glyphs.isEmpty()) return emptyList()

    val horizontalGlyphs = mutableListOf<TextPosition>()
    val verticalGlyphs = mutableListOf<TextPosition>()

    for (tp in glyphs) {
      val unicode = tp.unicode ?: continue
      if (unicode.isBlank()) continue
      val dir = (((tp.dir + pageRotation) % 360f) + 360f) % 360f
      if (abs(dir - 90f) < 15f || abs(dir - 270f) < 15f) {
        verticalGlyphs.add(tp)
      } else {
        horizontalGlyphs.add(tp)
      }
    }

    val result = mutableListOf<PdfTextSpan>()
    result.addAll(mergeHorizontalGlyphs(horizontalGlyphs, verticalDividers))
    result.addAll(mergeVerticalGlyphs(verticalGlyphs, pageRotation))
    return result
  }

  private fun mergeHorizontalGlyphs(
    glyphs: List<TextPosition>,
    verticalDividers: List<PdfLineSegment>
  ): List<PdfTextSpan> {
    if (glyphs.isEmpty()) return emptyList()

    // Cluster into baseline rows first, then sort left-to-right within each row.
    val sortedByY = glyphs.sortedWith(compareBy<TextPosition> { it.yDirAdj }.thenBy { it.xDirAdj })
    val rows = mutableListOf<MutableList<TextPosition>>()

    for (tp in sortedByY) {
      val yTol = max(2.2f, tp.fontSizeInPt * 0.35f)
      val targetRow = rows.lastOrNull()?.takeIf { row ->
        abs(row[0].yDirAdj - tp.yDirAdj) <= yTol
      }
      if (targetRow != null) {
        targetRow.add(tp)
      } else {
        rows.add(mutableListOf(tp))
      }
    }

    val spans = mutableListOf<PdfTextSpan>()
    for (row in rows) {
      row.sortBy { it.xDirAdj }
      var sb = StringBuilder()
      var spanLeft = 0f
      var spanRight = 0f
      var spanTop = 0f
      var spanBottom = 0f
      var spanFontSize = 0f
      var lastY = 0f
      var lastSpaceWidth = 0f
      var hasActive = false

      fun flush() {
        if (hasActive) {
          val text = sb.toString().trim()
          if (text.isNotEmpty()) {
            spans.add(
              PdfTextSpan(
                text = text,
                left = spanLeft,
                top = spanTop,
                right = spanRight,
                bottom = spanBottom,
                fontSize = spanFontSize,
                isVertical = false
              )
            )
          }
          sb = StringBuilder()
          hasActive = false
        }
      }

      for (tp in row) {
        val gLeft = tp.xDirAdj
        val gWidth = tp.widthDirAdj.coerceAtLeast(0.5f)
        val gRight = gLeft + gWidth
        val gHeight = max(tp.heightDir, tp.fontSizeInPt * 0.85f).coerceAtLeast(4f)
        val gTop = tp.yDirAdj - gHeight
        val gBottom = tp.yDirAdj + gHeight * 0.2f
        val spaceW = tp.widthOfSpace.takeIf { it > 0.5f && it < tp.fontSizeInPt * 1.5f }
          ?: (tp.fontSizeInPt * 0.28f)

        if (!hasActive) {
          hasActive = true
          sb.append(tp.unicode)
          spanLeft = gLeft
          spanRight = gRight
          spanTop = gTop
          spanBottom = gBottom
          spanFontSize = tp.fontSizeInPt.coerceAtLeast(4f)
          lastY = tp.yDirAdj
          lastSpaceWidth = spaceW
          continue
        }

        val gap = gLeft - spanRight
        val maxMergeGap = max(max(spanFontSize, tp.fontSizeInPt) * 0.95f, max(lastSpaceWidth, spaceW) * 2.3f)
          .coerceAtLeast(6.0f)

        val crossesDivider = gap > 0.5f && verticalDividers.any { line ->
          line.centerX in (spanRight - 0.8f)..(gLeft + 0.8f) &&
            lastY in (line.minY - 1.5f)..(line.maxY + 1.5f)
        }

        if (crossesDivider || gap > maxMergeGap || gap < -max(spanFontSize, 4f)) {
          flush()
          hasActive = true
          sb.append(tp.unicode)
          spanLeft = gLeft
          spanRight = gRight
          spanTop = gTop
          spanBottom = gBottom
          spanFontSize = tp.fontSizeInPt.coerceAtLeast(4f)
          lastY = tp.yDirAdj
          lastSpaceWidth = spaceW
        } else {
          val spaceThreshold = max(min(lastSpaceWidth, spaceW) * 0.4f, spanFontSize * 0.16f).coerceAtLeast(1.3f)
          if (gap > spaceThreshold && sb.isNotEmpty() && !sb.last().isWhitespace()) {
            sb.append(' ')
          }
          sb.append(tp.unicode)
          spanLeft = min(spanLeft, gLeft)
          spanRight = max(spanRight, gRight)
          spanTop = min(spanTop, gTop)
          spanBottom = max(spanBottom, gBottom)
          spanFontSize = max(spanFontSize, tp.fontSizeInPt.coerceAtLeast(4f))
          lastY = tp.yDirAdj
          lastSpaceWidth = spaceW
        }
      }
      flush()
    }

    return spans
  }

  private fun mergeVerticalGlyphs(glyphs: List<TextPosition>, pageRotation: Int): List<PdfTextSpan> {
    if (glyphs.isEmpty()) return emptyList()

    val sorted = glyphs.sortedWith(compareBy<TextPosition> { it.xDirAdj }.thenBy { it.yDirAdj })
    val columns = mutableListOf<MutableList<TextPosition>>()

    for (tp in sorted) {
      val xTol = max(3.0f, tp.fontSizeInPt * 0.5f)
      val col = columns.lastOrNull()?.takeIf { abs(it[0].xDirAdj - tp.xDirAdj) <= xTol }
      if (col != null) {
        col.add(tp)
      } else {
        columns.add(mutableListOf(tp))
      }
    }

    val spans = mutableListOf<PdfTextSpan>()
    for (col in columns) {
      // Determine reading direction: 270 deg reads bottom-to-top in screen coordinates
      val dir = (((col[0].dir + pageRotation) % 360f) + 360f) % 360f
      val ordered = if (abs(dir - 270f) < 15f) {
        col.sortedByDescending { it.yDirAdj }
      } else {
        col.sortedBy { it.yDirAdj }
      }

      val sb = StringBuilder()
      var left = Float.MAX_VALUE
      var top = Float.MAX_VALUE
      var right = -Float.MAX_VALUE
      var bottom = -Float.MAX_VALUE
      var fontSize = 8f

      var prevY: Float? = null
      for (tp in ordered) {
        val gLeft = tp.xDirAdj
        val gTop = tp.yDirAdj - max(tp.heightDir, tp.fontSizeInPt)
        val gRight = tp.xDirAdj + max(tp.widthDirAdj, tp.fontSizeInPt * 0.6f)
        val gBottom = tp.yDirAdj + tp.fontSizeInPt * 0.3f

        if (prevY != null && abs(tp.yDirAdj - prevY) > max(tp.fontSizeInPt * 1.1f, 8f)) {
          if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
        }
        sb.append(tp.unicode)
        left = min(left, gLeft)
        top = min(top, gTop)
        right = max(right, gRight)
        bottom = max(bottom, gBottom)
        fontSize = max(fontSize, tp.fontSizeInPt)
        prevY = tp.yDirAdj
      }

      val text = sb.toString().trim()
      if (text.isNotEmpty()) {
        spans.add(
          PdfTextSpan(
            text = text,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            fontSize = fontSize,
            isVertical = true
          )
        )
      }
    }

    return spans
  }

  private class VectorCollector(
    page: PDPage,
    private val cropBox: PDRectangle,
    private val rotation: Int,
    private val pageWidth: Float,
    private val pageHeight: Float
  ) : PDFGraphicsStreamEngine(page) {

    val lines = mutableListOf<PdfLineSegment>()
    val rects = mutableListOf<PdfCellRect>()

    private val subpaths = mutableListOf<MutableList<PointF>>()
    private var currentSubpath: MutableList<PointF>? = null

    private fun toTopDown(pdfX: Float, pdfY: Float): PointF {
      val rx = pdfX - cropBox.lowerLeftX
      val ry = pdfY - cropBox.lowerLeftY
      return when (rotation) {
        90 -> PointF(ry, rx)
        180 -> PointF(cropBox.width - rx, ry)
        270 -> PointF(cropBox.height - ry, cropBox.width - rx)
        else -> PointF(rx, cropBox.height - ry)
      }
    }

    override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) {
      val rectPath = mutableListOf(
        toTopDown(p0.x, p0.y),
        toTopDown(p1.x, p1.y),
        toTopDown(p2.x, p2.y),
        toTopDown(p3.x, p3.y),
        toTopDown(p0.x, p0.y)
      )
      subpaths.add(rectPath)
      currentSubpath = rectPath
    }

    override fun drawImage(pdImage: PDImage?) {
      // Not needed for vector grid extraction.
    }

    override fun clip(windingRule: Path.FillType?) {
      // Clipping rectangles are cleared in endPath() without drawing.
    }

    override fun moveTo(x: Float, y: Float) {
      val pt = toTopDown(x, y)
      val path = mutableListOf(pt)
      subpaths.add(path)
      currentSubpath = path
    }

    override fun lineTo(x: Float, y: Float) {
      val pt = toTopDown(x, y)
      val path = currentSubpath ?: mutableListOf<PointF>().also {
        subpaths.add(it)
        currentSubpath = it
      }
      path.add(pt)
    }

    override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
      lineTo(x3, y3)
    }

    override fun getCurrentPoint(): PointF {
      return currentSubpath?.lastOrNull() ?: PointF(0f, 0f)
    }

    override fun closePath() {
      val path = currentSubpath ?: return
      if (path.size >= 2) {
        val first = path.first()
        val last = path.last()
        if (abs(first.x - last.x) > 0.1f || abs(first.y - last.y) > 0.1f) {
          path.add(PointF(first.x, first.y))
        }
      }
    }

    override fun endPath() {
      subpaths.clear()
      currentSubpath = null
    }

    override fun strokePath() {
      for (path in subpaths) {
        emitStrokedPath(path)
      }
      endPath()
    }

    override fun fillPath(windingRule: Path.FillType?) {
      for (path in subpaths) {
        emitFilledPath(path)
      }
      endPath()
    }

    override fun fillAndStrokePath(windingRule: Path.FillType?) {
      for (path in subpaths) {
        emitFilledPath(path)
        emitStrokedPath(path)
      }
      endPath()
    }

    override fun shadingFill(shadingName: com.tom_roush.pdfbox.cos.COSName?) {
      endPath()
    }

    private fun emitStrokedPath(path: List<PointF>) {
      if (path.size < 2) return
      for (i in 0 until path.lastIndex) {
        val a = path[i]
        val b = path[i + 1]
        val seg = PdfLineSegment(a.x, a.y, b.x, b.y)
        if (seg.isHorizontal || seg.isVertical) {
          lines.add(seg)
        }
      }
      maybeAddCellRect(path)
    }

    private fun emitFilledPath(path: List<PointF>) {
      if (path.size < 3) return
      var minX = Float.MAX_VALUE
      var minY = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE
      var maxY = -Float.MAX_VALUE
      for (p in path) {
        minX = min(minX, p.x)
        minY = min(minY, p.y)
        maxX = max(maxX, p.x)
        maxY = max(maxY, p.y)
      }
      val w = maxX - minX
      val h = maxY - minY

      // Thin filled rectangles are frequently used by PDF generators (e.g. PDFium/Excel) for table borders.
      if (w <= 3.0f && h >= 4.0f) {
        val cx = (minX + maxX) * 0.5f
        lines.add(PdfLineSegment(cx, minY, cx, maxY))
      } else if (h <= 3.0f && w >= 4.0f) {
        val cy = (minY + maxY) * 0.5f
        lines.add(PdfLineSegment(minX, cy, maxX, cy))
      } else {
        maybeAddCellRect(path)
      }
    }

    private fun maybeAddCellRect(path: List<PointF>) {
      if (path.size < 4) return
      var minX = Float.MAX_VALUE
      var minY = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE
      var maxY = -Float.MAX_VALUE
      for (p in path) {
        minX = min(minX, p.x)
        minY = min(minY, p.y)
        maxX = max(maxX, p.x)
        maxY = max(maxY, p.y)
      }
      val w = maxX - minX
      val h = maxY - minY
      if (w >= 10f && h >= 8f && !(w > pageWidth * 0.94f && h > pageHeight * 0.94f)) {
        rects.add(PdfCellRect(minX, minY, maxX, maxY))
      }
    }
  }

  private object NoOpWriter : Writer() {
    override fun write(cbuf: CharArray, off: Int, len: Int) {}
    override fun flush() {}
    override fun close() {}
  }
}
