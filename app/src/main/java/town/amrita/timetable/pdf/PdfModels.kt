package town.amrita.timetable.pdf

import town.amrita.timetable.models.Timetable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PdfTextSpan(
  val text: String,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val fontSize: Float,
  val isVertical: Boolean = false
) {
  val centerX: Float get() = (left + right) * 0.5f
  val centerY: Float get() = (top + bottom) * 0.5f
  val width: Float get() = (right - left).coerceAtLeast(0f)
  val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

data class PdfLineSegment(
  val x1: Float,
  val y1: Float,
  val x2: Float,
  val y2: Float
) {
  val minX: Float get() = min(x1, x2)
  val maxX: Float get() = max(x1, x2)
  val minY: Float get() = min(y1, y2)
  val maxY: Float get() = max(y1, y2)
  val isHorizontal: Boolean get() = abs(y1 - y2) <= 2.0f && (maxX - minX) >= 4.0f
  val isVertical: Boolean get() = abs(x1 - x2) <= 2.0f && (maxY - minY) >= 4.0f
  val centerX: Float get() = (x1 + x2) * 0.5f
  val centerY: Float get() = (y1 + y2) * 0.5f
}

data class PdfCellRect(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float
) {
  val width: Float get() = (right - left).coerceAtLeast(0f)
  val height: Float get() = (bottom - top).coerceAtLeast(0f)
  val centerX: Float get() = (left + right) * 0.5f
  val centerY: Float get() = (top + bottom) * 0.5f
}

data class PdfPageData(
  val pageIndex: Int,
  val width: Float,
  val height: Float,
  val textSpans: List<PdfTextSpan>,
  val lines: List<PdfLineSegment>,
  val rects: List<PdfCellRect>,
  val usedOcr: Boolean = false
)

data class PdfTimetableMetadata(
  val title: String? = null,
  val department: String? = null,
  val className: String? = null,
  val semester: String? = null,
  val venue: String? = null,
  val advisors: List<String> = emptyList(),
  val totalSummary: String? = null
)

data class PdfParseResult(
  val timetable: Timetable,
  val metadata: PdfTimetableMetadata,
  val warnings: List<String>,
  val jsonString: String
)

data class PdfSectionResult(
  val label: String,
  val result: PdfParseResult
)
