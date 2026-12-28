package town.amrita.timetable.pdf

import kotlinx.serialization.json.Json
import town.amrita.timetable.models.ConfigOption
import town.amrita.timetable.models.ConfigValue
import town.amrita.timetable.models.Slot
import town.amrita.timetable.models.SlotChoice
import town.amrita.timetable.models.Subject
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.TimetableSlot
import town.amrita.timetable.models.validate
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object PdfTimetableParser {

  private val prettyJson = Json {
    prettyPrint = true
  }

  private val DAY_NAME_MAP = mapOf(
    "monday" to DayOfWeek.MONDAY,
    "mon" to DayOfWeek.MONDAY,
    "tuesday" to DayOfWeek.TUESDAY,
    "tue" to DayOfWeek.TUESDAY,
    "tues" to DayOfWeek.TUESDAY,
    "wednesday" to DayOfWeek.WEDNESDAY,
    "wed" to DayOfWeek.WEDNESDAY,
    "weds" to DayOfWeek.WEDNESDAY,
    "thursday" to DayOfWeek.THURSDAY,
    "thu" to DayOfWeek.THURSDAY,
    "thur" to DayOfWeek.THURSDAY,
    "thurs" to DayOfWeek.THURSDAY,
    "friday" to DayOfWeek.FRIDAY,
    "fri" to DayOfWeek.FRIDAY,
    "saturday" to DayOfWeek.SATURDAY,
    "sat" to DayOfWeek.SATURDAY,
    "sunday" to DayOfWeek.SUNDAY,
    "sun" to DayOfWeek.SUNDAY
  )

  internal val TIME_RANGE_REGEX = Regex(
    """(\d{1,2})\s*[.:]\s*(\d{2})\s*(am|pm)?\s*(?:[-–—~]+|\bto\b)\s*(\d{1,2})\s*[.:]\s*(\d{2})\s*(am|pm)?""",
    RegexOption.IGNORE_CASE
  )

  private val SLOT_LABEL_REGEX = Regex(
    """\b(?:slot|period|hour|hr)\s*#?\s*(\d+)\b""",
    RegexOption.IGNORE_CASE
  )

  private val BREAK_KEYWORD_REGEX = Regex(
    """\b(?:short\s*break|lunch\s*break|tea\s*break|break|lunch|recess)\b""",
    RegexOption.IGNORE_CASE
  )

  private val COURSE_CODE_PREFIX_REGEX = Regex(
    """^([0-9]{2}[A-Z]{2,5}[0-9]{2,4}[A-Z]?|[A-Z]{2,5}[0-9]{3,4}[A-Z]?)\s*[-–:_]\s*(.+)$"""
  )

  private val COURSE_CODE_SPACE_REGEX = Regex(
    """^([0-9]{2}[A-Z]{2,5}[0-9]{2,4}[A-Z]?)\s+(.+)$"""
  )

  private val COURSE_CODE_ONLY_REGEX = Regex(
    """^([0-9]{2}[A-Z]{2,5}[0-9]{2,4}[A-Z]?|[A-Z]{2,5}[0-9]{3,4}[A-Z]?)$"""
  )

  private val BATCH_PREFIX_REGEX = Regex(
    """^(?:batch|grp|group|sec|section)\s*[A-Za-z0-9]+\s*[:\-]\s*(.+)$""",
    RegexOption.IGNORE_CASE
  )

  private val LAB_INDICATOR_REGEX = Regex(
    """(?:^|[\s_\-/(])lab(?:[\s_\-/0-9)]|$)""",
    RegexOption.IGNORE_CASE
  )

  private val FREE_CELL_REGEX = Regex(
    """^(?:free|free\s*period|no\s*class|none|nil|-+|—+)$""",
    RegexOption.IGNORE_CASE
  )

  private val STOP_WORDS = setOf(
    "to", "and", "of", "in", "for", "the", "a", "an", "on", "with", "by", "at", "from"
  )

  private data class DayRow(
    val day: DayOfWeek,
    val span: PdfTextSpan,
    val top: Float,
    val bottom: Float
  )

  private data class HeaderColumn(
    val left: Float,
    val right: Float,
    val headerText: String,
    val gridColumnText: String,
    val slotNumber: Int?,
    val timeRange: TimetableSlot?,
    val isBreak: Boolean
  ) {
    val width: Float get() = right - left
    val centerX: Float get() = (left + right) * 0.5f
  }

  private data class CourseInfo(
    val code: String,
    val name: String,
    val ltp: String?,
    val faculty: List<String>
  ) {
    val isPureLabCourse: Boolean
      get() {
        val parts = ltp?.split("-")?.mapNotNull { it.trim().toIntOrNull() } ?: return false
        return parts.size == 3 && parts[0] == 0 && parts[1] == 0 && parts[2] > 0
      }
  }

  private data class DayColumn(
    val day: DayOfWeek,
    val span: PdfTextSpan,
    val left: Float,
    val right: Float
  )

  private data class SlotRow(
    val top: Float,
    val bottom: Float,
    val headerText: String,
    val gridRowText: String,
    val slotNumber: Int?,
    val timeRange: TimetableSlot?,
    val isBreak: Boolean
  ) {
    val height: Float get() = bottom - top
    val centerY: Float get() = (top + bottom) * 0.5f
  }

  private sealed class DetectedGrid {
    abstract val page: PdfPageData
    abstract val gridTop: Float
    abstract val gridBottom: Float
    abstract val dayCount: Int

    data class Standard(
      override val page: PdfPageData,
      val dayRows: List<DayRow>,
      override val gridTop: Float,
      override val gridBottom: Float
    ) : DetectedGrid() {
      override val dayCount: Int get() = dayRows.size
    }

    data class Transposed(
      override val page: PdfPageData,
      val dayColumns: List<DayColumn>,
      val headerTop: Float,
      val headerBottom: Float,
      val slotRows: List<SlotRow>,
      val allRows: List<SlotRow>,
      override val gridTop: Float,
      override val gridBottom: Float
    ) : DetectedGrid() {
      override val dayCount: Int get() = dayColumns.size
    }
  }

  fun parse(pages: List<PdfPageData>): PdfParseResult {
    return parseAllSections(pages).first().result
  }

  fun parseAllSections(pages: List<PdfPageData>): List<PdfSectionResult> {
    require(pages.isNotEmpty()) { "PDF contains no pages" }

    val allGrids = findAllGrids(pages)
    if (allGrids.isEmpty()) {
      throw IllegalArgumentException("Could not find a timetable grid with weekday rows in this PDF")
    }

    val pagesWithGrids = allGrids.map { it.page.pageIndex }.toSet()
    val gridsByPage = allGrids.groupBy { it.page.pageIndex }

    val rawSections = allGrids.mapIndexed { idx, grid ->
      val samePageGrids = gridsByPage[grid.page.pageIndex].orEmpty()
      val posOnPage = samePageGrids.indexOf(grid)

      val sectionTop = if (posOnPage > 0) {
        samePageGrids[posOnPage - 1].gridBottom + 4f
      } else {
        0f
      }
      val sectionBottom = if (posOnPage < samePageGrids.lastIndex) {
        samePageGrids[posOnPage + 1].gridTop - 12f
      } else {
        grid.page.height
      }

      // Only scan subsequent pages for continuation course tables if this is the last grid on its page
      // and the subsequent pages do not belong to another section's grid.
      val allowSubsequentPages = posOnPage == samePageGrids.lastIndex
      val parseResult = parseSingleGrid(
        pages = pages,
        grid = grid,
        sectionTop = sectionTop,
        sectionBottom = sectionBottom,
        allowSubsequentPages = allowSubsequentPages,
        pagesWithGrids = pagesWithGrids
      )

      val baseLabel = buildSectionLabel(parseResult.metadata, grid.page.pageIndex, idx, samePageGrids.size > 1)
      baseLabel to parseResult
    }

    // Deduplicate labels if multiple sections share the exact same heading.
    val labelCounts = rawSections.groupingBy { it.first }.eachCount()
    val seenLabels = mutableMapOf<String, Int>()

    return rawSections.map { (label, result) ->
      val uniqueLabel = if ((labelCounts[label] ?: 0) > 1) {
        val count = (seenLabels[label] ?: 0) + 1
        seenLabels[label] = count
        "$label ($count)"
      } else {
        label
      }
      PdfSectionResult(label = uniqueLabel, result = result)
    }
  }

  private fun buildSectionLabel(
    metadata: PdfTimetableMetadata,
    pageIndex: Int,
    sectionIndex: Int,
    multipleOnSamePage: Boolean
  ): String {
    val primary = metadata.className?.takeIf { it.isNotBlank() }
      ?: metadata.title?.takeIf { it.isNotBlank() }
      ?: if (multipleOnSamePage) "Section ${sectionIndex + 1}" else "Page ${pageIndex + 1}"

    val venue = metadata.venue?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) }
    return if (venue != null && primary.length < 28) "$primary ($venue)" else primary
  }

  private fun parseSingleGrid(
    pages: List<PdfPageData>,
    grid: DetectedGrid,
    sectionTop: Float,
    sectionBottom: Float,
    allowSubsequentPages: Boolean,
    pagesWithGrids: Set<Int>
  ): PdfParseResult {
    return when (grid) {
      is DetectedGrid.Standard -> parseStandardGrid(
        pages = pages,
        grid = grid,
        sectionTop = sectionTop,
        sectionBottom = sectionBottom,
        allowSubsequentPages = allowSubsequentPages,
        pagesWithGrids = pagesWithGrids
      )
      is DetectedGrid.Transposed -> parseTransposedGrid(
        pages = pages,
        grid = grid,
        sectionTop = sectionTop,
        sectionBottom = sectionBottom,
        allowSubsequentPages = allowSubsequentPages,
        pagesWithGrids = pagesWithGrids
      )
    }
  }

  private fun parseStandardGrid(
    pages: List<PdfPageData>,
    grid: DetectedGrid.Standard,
    sectionTop: Float,
    sectionBottom: Float,
    allowSubsequentPages: Boolean,
    pagesWithGrids: Set<Int>
  ): PdfParseResult {
    val gridPage = grid.page
    val dayRows = grid.dayRows
    val gridTop = grid.gridTop
    val gridBottom = grid.gridBottom

    val (slotColumns, allHeaderCols) = detectSlotColumns(gridPage, dayRows, gridTop, gridBottom, sectionTop)
    if (slotColumns.isEmpty()) {
      throw IllegalArgumentException("Could not detect timetable slot columns in this PDF")
    }

    val warnings = mutableListOf<String>()

    val slotTimes = if (slotColumns.all { it.timeRange != null }) {
      normalizeSlotSequence(slotColumns.map { it.timeRange!! })
    } else {
      if (slotColumns.any { it.timeRange != null }) {
        warnings.add("Some slot columns were missing time ranges; falling back to default slot timings.")
      }
      null
    }

    val courseExtract = extractCourseTable(
      pages = pages,
      gridPageIndex = gridPage.pageIndex,
      minYOnGridPage = gridBottom - 2f,
      maxYOnGridPage = sectionBottom,
      allowSubsequentPages = allowSubsequentPages,
      pagesWithGrids = pagesWithGrids
    )
    val courseMap = courseExtract.courses
    val metadata = extractMetadata(gridPage, sectionTop, gridTop, courseExtract.totalSummary)

    val subjects = linkedMapOf<String, Subject>()
    val config = linkedMapOf<String, ConfigOption>()
    val slots = linkedMapOf<String, Slot>()
    val optionSignatureToSlotName = mutableMapOf<List<String>, String>()
    val schedule = linkedMapOf<DayOfWeek, List<String>>()

    for (course in courseMap.values) {
      subjects[course.code] = Subject(
        name = course.name,
        code = course.code,
        faculty = course.faculty,
        shortName = generateShortName(course.name, course.code)
      )
    }

    val hasGridVerticalLines = hasVerticalGridDividers(gridPage, slotColumns, gridTop, gridBottom)
    val dayColRight = slotColumns.first().left

    for (dayRow in dayRows) {
      val rowEntries = MutableList(slotColumns.size) { "FREE" }
      val cellGroups = groupRowSlotsIntoCells(
        page = gridPage,
        dayRow = dayRow,
        slotColumns = slotColumns,
        allHeaderCols = allHeaderCols,
        hasGridVerticalLines = hasGridVerticalLines,
        dayColRight = dayColRight
      )

      for (cellRange in cellGroups) {
        val startIdx = cellRange.first
        val endIdx = cellRange.last
        val cellLeft = slotColumns[startIdx].left
        val cellRight = slotColumns[endIdx].right
        val rawText = extractCellText(
          page = gridPage,
          left = cellLeft,
          top = dayRow.top,
          right = cellRight,
          bottom = dayRow.bottom
        )

        val scheduleToken = mapCellTextToScheduleToken(
          rawText = rawText,
          courseMap = courseMap,
          subjects = subjects,
          config = config,
          slots = slots,
          optionSignatureToSlotName = optionSignatureToSlotName,
          warnings = warnings
        )

        for (slotIdx in startIdx..endIdx) {
          rowEntries[slotIdx] = scheduleToken
        }
      }

      schedule[dayRow.day] = rowEntries
    }

    ensureUniqueShortNames(subjects)

    val timetable = Timetable(
      subjects = subjects,
      config = config,
      slots = slots,
      schedule = schedule,
      slotTimes = slotTimes
    )

    val validationErrors = timetable.validate()
    if (validationErrors.isNotEmpty()) {
      throw IllegalStateException("Converted timetable failed validation: ${validationErrors.joinToString("; ")}")
    }

    val jsonString = prettyJson.encodeToString(Timetable.serializer(), timetable)
    return PdfParseResult(
      timetable = timetable,
      metadata = metadata,
      warnings = warnings.distinct(),
      jsonString = jsonString
    )
  }

  private fun parseTransposedGrid(
    pages: List<PdfPageData>,
    grid: DetectedGrid.Transposed,
    sectionTop: Float,
    sectionBottom: Float,
    allowSubsequentPages: Boolean,
    pagesWithGrids: Set<Int>
  ): PdfParseResult {
    val gridPage = grid.page
    val dayColumns = grid.dayColumns
    val slotRows = grid.slotRows
    val allRows = grid.allRows

    val warnings = mutableListOf<String>()

    val slotTimes = if (slotRows.all { it.timeRange != null }) {
      normalizeSlotSequence(slotRows.map { it.timeRange!! })
    } else {
      if (slotRows.any { it.timeRange != null }) {
        warnings.add("Some slot rows were missing time ranges; falling back to default slot timings.")
      }
      null
    }

    val courseExtract = extractCourseTable(
      pages = pages,
      gridPageIndex = gridPage.pageIndex,
      minYOnGridPage = grid.gridBottom - 2f,
      maxYOnGridPage = sectionBottom,
      allowSubsequentPages = allowSubsequentPages,
      pagesWithGrids = pagesWithGrids
    )
    val courseMap = courseExtract.courses
    val metadata = extractMetadata(gridPage, sectionTop, grid.headerTop, courseExtract.totalSummary)

    val subjects = linkedMapOf<String, Subject>()
    val config = linkedMapOf<String, ConfigOption>()
    val slots = linkedMapOf<String, Slot>()
    val optionSignatureToSlotName = mutableMapOf<List<String>, String>()
    val schedule = linkedMapOf<DayOfWeek, List<String>>()

    for (course in courseMap.values) {
      subjects[course.code] = Subject(
        name = course.name,
        code = course.code,
        faculty = course.faculty,
        shortName = generateShortName(course.name, course.code)
      )
    }

    val gridLeft = dayColumns.first().left
    val gridRight = dayColumns.last().right
    val hasGridHorizontalLines = hasHorizontalGridDividers(gridPage, slotRows, gridLeft, gridRight)
    val headerBottom = grid.headerBottom

    for (dayCol in dayColumns) {
      val colEntries = MutableList(slotRows.size) { "FREE" }
      val cellGroups = groupColumnSlotsIntoCells(
        page = gridPage,
        dayCol = dayCol,
        slotRows = slotRows,
        allRows = allRows,
        hasGridHorizontalLines = hasGridHorizontalLines,
        headerBottom = headerBottom
      )

      for (cellRange in cellGroups) {
        val startIdx = cellRange.first
        val endIdx = cellRange.last
        val cellTop = slotRows[startIdx].top
        val cellBottom = slotRows[endIdx].bottom
        val rawText = extractCellText(
          page = gridPage,
          left = dayCol.left,
          top = cellTop,
          right = dayCol.right,
          bottom = cellBottom
        )

        val scheduleToken = mapCellTextToScheduleToken(
          rawText = rawText,
          courseMap = courseMap,
          subjects = subjects,
          config = config,
          slots = slots,
          optionSignatureToSlotName = optionSignatureToSlotName,
          warnings = warnings
        )

        for (slotIdx in startIdx..endIdx) {
          colEntries[slotIdx] = scheduleToken
        }
      }

      schedule[dayCol.day] = colEntries
    }

    ensureUniqueShortNames(subjects)

    val timetable = Timetable(
      subjects = subjects,
      config = config,
      slots = slots,
      schedule = schedule,
      slotTimes = slotTimes
    )

    val validationErrors = timetable.validate()
    if (validationErrors.isNotEmpty()) {
      throw IllegalStateException("Converted timetable failed validation: ${validationErrors.joinToString("; ")}")
    }

    val jsonString = prettyJson.encodeToString(Timetable.serializer(), timetable)
    return PdfParseResult(
      timetable = timetable,
      metadata = metadata,
      warnings = warnings.distinct(),
      jsonString = jsonString
    )
  }

  private fun findAllGrids(pages: List<PdfPageData>): List<DetectedGrid> {
    val result = mutableListOf<DetectedGrid>()
    for (page in pages) {
      val pageGrids = detectGridsOnPage(page)
      result.addAll(pageGrids)
    }
    return result
  }

  private fun detectGridsOnPage(page: PdfPageData): List<DetectedGrid> {
    val standardGroups = detectDayRowGroups(page)
    val transposedGroups = detectTransposedGrids(page)

    if (standardGroups.isEmpty() && transposedGroups.isEmpty()) return emptyList()

    val candidates = mutableListOf<DetectedGrid>()
    for (rows in standardGroups) {
      candidates.add(
        DetectedGrid.Standard(
          page = page,
          dayRows = rows,
          gridTop = rows.first().top,
          gridBottom = rows.last().bottom
        )
      )
    }
    candidates.addAll(transposedGroups)

    // Sort top-to-bottom on the page and keep non-overlapping grids (preferring higher dayCount on overlap).
    val sorted = candidates.sortedByDescending { it.dayCount }
    val accepted = mutableListOf<DetectedGrid>()
    for (cand in sorted) {
      val overlapsExisting = accepted.any { existing ->
        overlapLength(cand.gridTop, cand.gridBottom, existing.gridTop, existing.gridBottom) > 15f
      }
      if (!overlapsExisting) {
        accepted.add(cand)
      }
    }

    return accepted.sortedBy { it.gridTop }
  }

  private fun detectDayRowGroups(page: PdfPageData): List<List<DayRow>> {
    val candidates = page.textSpans
      .filter { !it.isVertical }
      .mapNotNull { span ->
        val normalized = span.text.trim().lowercase(Locale.ROOT)
          .replace(Regex("[^a-z]"), "")
        val day = DAY_NAME_MAP[normalized] ?: return@mapNotNull null
        day to span
      }

    if (candidates.isEmpty()) return emptyList()

    // Cluster by left x-coordinate first.
    val xClusters = mutableListOf<MutableList<Pair<DayOfWeek, PdfTextSpan>>>()
    for (item in candidates.sortedBy { it.second.left }) {
      val cluster = xClusters.firstOrNull { existing ->
        abs(existing[0].second.left - item.second.left) <= 38f
      }
      if (cluster != null) {
        cluster.add(item)
      } else {
        xClusters.add(mutableListOf(item))
      }
    }

    // Within each x-cluster, split into separate vertical sections if Monday..Friday repeats down the page.
    val rawGroups = mutableListOf<List<Pair<DayOfWeek, PdfTextSpan>>>()
    for (xCluster in xClusters) {
      val sortedY = xCluster.sortedBy { it.second.centerY }
      var currentGroup = mutableListOf<Pair<DayOfWeek, PdfTextSpan>>()
      for (item in sortedY) {
        val alreadyHasDay = currentGroup.any { it.first == item.first }
        val prevY = currentGroup.lastOrNull()?.second?.centerY
        val hugeGap = prevY != null && (item.second.centerY - prevY) > 160f
        if (alreadyHasDay || hugeGap) {
          if (currentGroup.size >= 3) rawGroups.add(currentGroup)
          currentGroup = mutableListOf(item)
        } else {
          currentGroup.add(item)
        }
      }
      if (currentGroup.size >= 3) rawGroups.add(currentGroup)
    }

    if (rawGroups.isEmpty()) return emptyList()

    return rawGroups.map { group ->
      val ordered = group.sortedBy { it.second.centerY }.distinctBy { it.first }
      val dayColMaxRight = ordered.maxOf { it.second.right }
      val groupMinY = ordered.first().second.centerY - 90f
      val groupMaxY = ordered.last().second.centerY + 90f

      val horizontalYs = clusterValues(
        page.lines
          .filter {
            it.isHorizontal &&
              (it.maxX - it.minX) >= 40f &&
              it.minX <= dayColMaxRight + 30f &&
              it.centerY in groupMinY..groupMaxY
          }
          .map { it.centerY },
        tolerance = 2.5f
      ).sorted()

      val medianSpacing = if (ordered.size >= 2) {
        val diffs = (1 until ordered.size).map { ordered[it].second.centerY - ordered[it - 1].second.centerY }.sorted()
        diffs[diffs.size / 2]
      } else {
        38f
      }

      ordered.mapIndexed { idx, (day, span) ->
        val prevMid = if (idx > 0) (ordered[idx - 1].second.centerY + span.centerY) * 0.5f else span.centerY - medianSpacing * 0.5f
        val nextMid = if (idx < ordered.lastIndex) (span.centerY + ordered[idx + 1].second.centerY) * 0.5f else span.centerY + medianSpacing * 0.5f

        val upperLimit = if (idx > 0) ordered[idx - 1].second.centerY else span.centerY - medianSpacing * 2.5f
        val lowerLimit = if (idx < ordered.lastIndex) ordered[idx + 1].second.centerY else span.centerY + medianSpacing * 2.5f

        val lineAbove = horizontalYs.lastOrNull { y ->
          y < span.centerY - 2f && y > upperLimit
        }
        val lineBelow = horizontalYs.firstOrNull { y ->
          y > span.centerY + 2f && y < lowerLimit
        }

        val top = lineAbove ?: prevMid
        val bottom = lineBelow ?: nextMid
        DayRow(day, span, top, bottom)
      }
    }
  }

  private fun detectTransposedGrids(page: PdfPageData): List<DetectedGrid.Transposed> {
    val candidates = page.textSpans
      .filter { !it.isVertical }
      .mapNotNull { span ->
        val normalized = span.text.trim().lowercase(Locale.ROOT)
          .replace(Regex("[^a-z]"), "")
        val day = DAY_NAME_MAP[normalized] ?: return@mapNotNull null
        day to span
      }

    if (candidates.size < 3) return emptyList()

    // Cluster weekday labels arranged horizontally along similar y-coordinates.
    val yClusters = mutableListOf<MutableList<Pair<DayOfWeek, PdfTextSpan>>>()
    for (item in candidates.sortedBy { it.second.centerY }) {
      val cluster = yClusters.firstOrNull { existing ->
        abs(existing[0].second.centerY - item.second.centerY) <= 18f
      }
      if (cluster != null) {
        cluster.add(item)
      } else {
        yClusters.add(mutableListOf(item))
      }
    }

    val validHeaderRows = yClusters
      .map { cluster -> cluster.sortedBy { it.second.centerX }.distinctBy { it.first } }
      .filter { group ->
        group.size >= 3 && (group.last().second.centerX - group.first().second.centerX) >= 90f
      }
      .sortedBy { it.first().second.centerY }

    if (validHeaderRows.isEmpty()) return emptyList()

    val grids = mutableListOf<DetectedGrid.Transposed>()
    for (idx in validHeaderRows.indices) {
      val headerSpans = validHeaderRows[idx]
      val headerTop = headerSpans.minOf { it.second.top }
      val headerBottom = headerSpans.maxOf { it.second.bottom }
      val maxSearchBottom = if (idx < validHeaderRows.lastIndex) {
        validHeaderRows[idx + 1].minOf { it.second.top } - 10f
      } else {
        page.height
      }

      // Compute day columns using vertical lines or midpoints between adjacent day header centers.
      val firstDayLeft = headerSpans.first().second.left
      val lastDayRight = headerSpans.last().second.right
      val vHeaderLines = clusterValues(
        page.lines.filter { line ->
          line.isVertical &&
            line.centerX >= firstDayLeft - 25f &&
            overlapLength(line.minY, line.maxY, headerTop - 8f, headerBottom + 12f) >= 6f
        }.map { it.centerX },
        tolerance = 3.0f
      ).sorted()

      val dayColumns = headerSpans.mapIndexed { dIdx, (day, span) ->
        val leftLine = vHeaderLines.lastOrNull { it <= span.centerX - 4f }
        val rightLine = vHeaderLines.firstOrNull { it >= span.centerX + 4f }
        val fallbackLeft = if (dIdx == 0) {
          span.left - 14f
        } else {
          (headerSpans[dIdx - 1].second.centerX + span.centerX) * 0.5f
        }
        val fallbackRight = if (dIdx == headerSpans.lastIndex) {
          max(lastDayRight + 20f, span.right + 14f)
        } else {
          (span.centerX + headerSpans[dIdx + 1].second.centerX) * 0.5f
        }
        val colLeft = leftLine?.takeIf { span.centerX - it in 6f..140f } ?: fallbackLeft
        val colRight = rightLine?.takeIf { it - span.centerX in 6f..140f } ?: fallbackRight
        DayColumn(day, span, colLeft, colRight)
      }

      val dayLeftBound = dayColumns.first().left
      val dayRightBound = dayColumns.last().right

      // Find slot/time labels on the left side below headerBottom.
      val leftSlotSpans = page.textSpans
        .filter { span ->
          !span.isVertical &&
            span.top >= headerBottom - 2f &&
            span.bottom <= maxSearchBottom &&
            span.right <= dayLeftBound + 8f &&
            (TIME_RANGE_REGEX.containsMatchIn(span.text) ||
              SLOT_LABEL_REGEX.containsMatchIn(span.text) ||
              BREAK_KEYWORD_REGEX.containsMatchIn(span.text))
        }
        .sortedBy { it.centerY }

      if (leftSlotSpans.isEmpty()) continue

      // Group vertically stacked slot label lines (e.g. "Slot 1\n08.55-09.45am").
      val rowClusters = mutableListOf<MutableList<PdfTextSpan>>()
      for (s in leftSlotSpans) {
        val target = rowClusters.lastOrNull()?.takeIf { existing ->
          val existingBottom = existing.maxOf { it.bottom }
          s.top - existingBottom <= 10f &&
            !(TIME_RANGE_REGEX.containsMatchIn(existing.joinToString(" ") { it.text }) &&
              TIME_RANGE_REGEX.containsMatchIn(s.text)) &&
            !(SLOT_LABEL_REGEX.containsMatchIn(existing.joinToString(" ") { it.text }) &&
              SLOT_LABEL_REGEX.containsMatchIn(s.text))
        }
        if (target != null) {
          target.add(s)
        } else {
          rowClusters.add(mutableListOf(s))
        }
      }

      if (rowClusters.size < 2) continue

      val rowCenters = rowClusters.map { c -> c.map { it.centerY }.average().toFloat() }
      val medianRowSpacing = if (rowCenters.size >= 2) {
        val diffs = (1 until rowCenters.size).map { rowCenters[it] - rowCenters[it - 1] }.sorted()
        diffs[diffs.size / 2]
      } else {
        36f
      }

      val horizontalLines = clusterValues(
        page.lines.filter { line ->
          line.isHorizontal &&
            (line.maxX - line.minX) >= 40f &&
            line.centerY in (headerBottom - 4f)..(rowCenters.last() + medianRowSpacing * 1.5f)
        }.map { it.centerY },
        tolerance = 2.5f
      ).sorted()

      val rawSlotRows = rowClusters.mapIndexed { rIdx, cluster ->
        val centerY = rowCenters[rIdx]
        val prevMid = if (rIdx > 0) (rowCenters[rIdx - 1] + centerY) * 0.5f else max(headerBottom, centerY - medianRowSpacing * 0.5f)
        val nextMid = if (rIdx < rowClusters.lastIndex) (centerY + rowCenters[rIdx + 1]) * 0.5f else centerY + medianRowSpacing * 0.5f

        val upperLimit = if (rIdx > 0) rowCenters[rIdx - 1] else headerBottom - 2f
        val lowerLimit = if (rIdx < rowClusters.lastIndex) rowCenters[rIdx + 1] else centerY + medianRowSpacing * 1.8f

        val lineAbove = horizontalLines.lastOrNull { it < centerY - 2f && it > upperLimit }
        val lineBelow = horizontalLines.firstOrNull { it > centerY + 2f && it < lowerLimit }

        val top = lineAbove ?: prevMid
        val bottom = lineBelow ?: nextMid
        val headerText = joinLines(cluster.sortedBy { it.top })
        val gridRowText = page.textSpans
          .filter {
            !it.isVertical &&
              it.centerX in (dayLeftBound - 2f)..(dayRightBound + 2f) &&
              it.centerY in (top - 2f)..(bottom + 2f)
          }
          .sortedBy { it.left }
          .joinToString(" ") { it.text }

        val timeRange = TIME_RANGE_REGEX.find(headerText)?.let { parseTimeRange(it) }
        val slotNum = SLOT_LABEL_REGEX.find(headerText)?.groupValues?.getOrNull(1)?.toIntOrNull()
        SlotRow(
          top = top,
          bottom = bottom,
          headerText = headerText,
          gridRowText = gridRowText,
          slotNumber = slotNum,
          timeRange = timeRange,
          isBreak = false
        )
      }

      val hasAnySlotNum = rawSlotRows.any { it.slotNumber != null }
      val slotHeights = rawSlotRows.filter { it.slotNumber != null }.map { it.height }.sorted()
      val medianHeight = slotHeights.getOrNull(slotHeights.size / 2) ?: 0f

      val classifiedRows = rawSlotRows.map { row ->
        val explicitBreak = BREAK_KEYWORD_REGEX.containsMatchIn(row.headerText) ||
          BREAK_KEYWORD_REGEX.containsMatchIn(row.gridRowText)
        val narrowNonSlot = hasAnySlotNum && row.slotNumber == null &&
          (row.height < medianHeight * 0.7f || (row.timeRange != null && row.gridRowText.isBlank()))
        row.copy(isBreak = explicitBreak || narrowNonSlot)
      }

      val classRows = classifiedRows.filter { !it.isBreak && (it.slotNumber != null || it.timeRange != null) }
      if (classRows.isEmpty()) continue

      grids.add(
        DetectedGrid.Transposed(
          page = page,
          dayColumns = dayColumns,
          headerTop = headerTop,
          headerBottom = headerBottom,
          slotRows = classRows,
          allRows = classifiedRows,
          gridTop = min(headerTop, classRows.first().top),
          gridBottom = classRows.last().bottom
        )
      )
    }

    return grids
  }

  private fun hasHorizontalGridDividers(
    page: PdfPageData,
    slotRows: List<SlotRow>,
    gridLeft: Float,
    gridRight: Float
  ): Boolean {
    if (slotRows.size < 2) return false
    var found = 0
    for (i in 0 until slotRows.lastIndex) {
      val boundaryY = (slotRows[i].bottom + slotRows[i + 1].top) * 0.5f
      val hasLine = page.lines.any { line ->
        line.isHorizontal &&
          abs(line.centerY - boundaryY) <= 4.5f &&
          overlapLength(line.minX, line.maxX, gridLeft, gridRight) >= (gridRight - gridLeft) * 0.15f
      }
      if (hasLine) found++
    }
    return found > 0
  }

  private fun groupColumnSlotsIntoCells(
    page: PdfPageData,
    dayCol: DayColumn,
    slotRows: List<SlotRow>,
    allRows: List<SlotRow>,
    hasGridHorizontalLines: Boolean,
    headerBottom: Float
  ): List<IntRange> {
    val colWidth = (dayCol.right - dayCol.left).coerceAtLeast(10f)
    val groups = mutableListOf<IntRange>()
    var i = 0

    while (i < slotRows.size) {
      var end = i
      while (end + 1 < slotRows.size) {
        val current = slotRows[end]
        val next = slotRows[end + 1]

        val hasBreakBetween = allRows.any { row ->
          row.isBreak && row.centerY > current.bottom - 2f && row.centerY < next.top + 2f
        }
        if (hasBreakBetween) break

        val boundaryY = (current.bottom + next.top) * 0.5f

        val hasHorizontalDivider = page.lines.any { line ->
          line.isHorizontal &&
            abs(line.centerY - boundaryY) <= 4.5f &&
            overlapLength(line.minX, line.maxX, dayCol.left, dayCol.right) >= colWidth * 0.45f
        }
        if (hasHorizontalDivider) break

        val hasSpanningRect = page.rects.any { rect ->
          rect.width <= colWidth * 1.6f &&
            rect.top >= headerBottom - 8f &&
            overlapLength(rect.left, rect.right, dayCol.left, dayCol.right) >= colWidth * 0.5f &&
            rect.top <= current.centerY &&
            rect.bottom >= next.centerY &&
            allRows.none { row -> row.isBreak && row.centerY in rect.top..rect.bottom }
        }

        val hasSpanningText = page.textSpans.any { span ->
          span.centerX in (dayCol.left - 2f)..(dayCol.right + 2f) &&
            span.top < boundaryY - 4f &&
            span.bottom > boundaryY + 4f
        }

        val bothHaveSeparateText = !hasSpanningRect && !hasSpanningText &&
          page.textSpans.any { span ->
            !span.isVertical &&
              span.centerX in (dayCol.left - 2f)..(dayCol.right + 2f) &&
              span.centerY in (current.top + 2f)..(boundaryY - 2f)
          } &&
          page.textSpans.any { span ->
            !span.isVertical &&
              span.centerX in (dayCol.left - 2f)..(dayCol.right + 2f) &&
              span.centerY in (boundaryY + 2f)..(next.bottom - 2f)
          }

        val shouldMerge = !bothHaveSeparateText && (hasSpanningRect || hasSpanningText || hasGridHorizontalLines)
        if (!shouldMerge) break

        end++
      }
      groups.add(i..end)
      i = end + 1
    }

    return groups
  }

  private fun detectSlotColumns(
    page: PdfPageData,
    dayRows: List<DayRow>,
    gridTop: Float,
    gridBottom: Float,
    sectionTop: Float = 0f
  ): Pair<List<HeaderColumn>, List<HeaderColumn>> {
    val daySpansMaxRight = dayRows.maxOf { it.span.right }

    // Find candidate header spans (Slot N / time ranges) above gridTop within this section.
    val maxHeaderLookback = 120f
    val minHeaderY = max(sectionTop, gridTop - maxHeaderLookback)
    val candidateHeaderSpans = page.textSpans.filter {
      !it.isVertical &&
        it.left >= daySpansMaxRight - 4f &&
        it.bottom >= minHeaderY &&
        it.top <= gridTop + 4f &&
        (TIME_RANGE_REGEX.containsMatchIn(it.text) || SLOT_LABEL_REGEX.containsMatchIn(it.text))
    }
    val firstHeaderSpanLeft = candidateHeaderSpans.minOfOrNull { it.left }

    // Find vertical line just to the right of the day labels.
    val verticalLinesInGrid = page.lines.filter {
      it.isVertical && it.maxY >= gridTop - 35f && it.minY <= gridBottom + 5f
    }

    val dayColMaxX = max(daySpansMaxRight + 45f, (firstHeaderSpanLeft ?: (daySpansMaxRight + 45f)) + 4f)
    val dayColDivider = verticalLinesInGrid
      .filter { it.centerX in (daySpansMaxRight - 4f)..dayColMaxX && (it.maxY - it.minY) >= (gridBottom - gridTop) * 0.4f }
      .minByOrNull { it.centerX }
      ?.centerX

    val dayColRight = dayColDivider ?: (daySpansMaxRight + 8f)

    val headerSpans = candidateHeaderSpans.filter { it.left >= dayColRight - 4f }

    val minHeaderContentTop = headerSpans.minOfOrNull { it.top } ?: (gridTop - 40f)

    // Find horizontal line capping the top of the slot header row(s).
    val headerTopLine = page.lines
      .filter {
        it.isHorizontal &&
          (it.maxX - it.minX) >= 60f &&
          it.centerY in (minHeaderContentTop - 16f)..(minHeaderContentTop + 4f)
      }
      .maxByOrNull { it.centerY }
      ?.centerY

    val headerTop = headerTopLine ?: (minHeaderContentTop - 4f)

    // Collect vertical dividers in the header band [headerTop, gridTop].
    val headerVerticalXs = clusterValues(
      page.lines
        .filter { line ->
          line.isVertical &&
            line.centerX >= dayColRight - 2f &&
            overlapLength(line.minY, line.maxY, headerTop, gridTop) >= max(8f, (gridTop - headerTop) * 0.35f)
        }
        .map { it.centerX },
      tolerance = 3.0f
    ).sorted()

    val gridRight = maxOf(
      headerVerticalXs.maxOrNull() ?: 0f,
      page.lines.filter { it.isHorizontal && it.centerY in (headerTop - 5f)..(gridBottom + 5f) }.maxOfOrNull { it.maxX } ?: 0f,
      page.rects.filter { it.top >= headerTop - 5f && it.bottom <= gridBottom + 5f }.maxOfOrNull { it.right } ?: 0f,
      page.textSpans.filter { it.top >= headerTop - 5f && it.bottom <= gridBottom + 5f }.maxOfOrNull { it.right } ?: 0f
    )

    val columnBounds: List<Pair<Float, Float>> = if (headerVerticalXs.size >= 3) {
      val xs = mutableListOf<Float>()
      if (headerVerticalXs.first() - dayColRight > 15f) {
        xs.add(dayColRight)
      }
      xs.addAll(headerVerticalXs)
      if (gridRight - xs.last() > 15f) {
        xs.add(gridRight)
      }
      (0 until xs.lastIndex).map { xs[it] to xs[it + 1] }.filter { (l, r) -> r - l >= 12f }
    } else {
      // Fallback for borderless PDFs: cluster header time/slot spans by x.
      buildBorderlessColumnBounds(page, headerTop, gridTop, dayColRight, gridRight)
    }

    val allCols = columnBounds.map { (left, right) ->
      val headerLines = page.textSpans
        .filter {
          !it.isVertical &&
            it.centerX in (left - 2f)..(right + 2f) &&
            it.centerY in (headerTop - 2f)..(gridTop + 2f)
        }
        .sortedWith(compareBy<PdfTextSpan> { it.top }.thenBy { it.left })

      val headerText = joinLines(headerLines)

      val gridColText = page.textSpans
        .filter {
          it.centerX in (left - 2f)..(right + 2f) &&
            it.centerY in (gridTop - 2f)..(gridBottom + 2f)
        }
        .sortedWith(compareBy<PdfTextSpan> { it.top }.thenBy { it.left })
        .joinToString(" ") { it.text }

      val timeMatch = TIME_RANGE_REGEX.find(headerText)
      val timeRange = timeMatch?.let { parseTimeRange(it) }
      val slotNum = SLOT_LABEL_REGEX.find(headerText)?.groupValues?.getOrNull(1)?.toIntOrNull()

      HeaderColumn(
        left = left,
        right = right,
        headerText = headerText,
        gridColumnText = gridColText,
        slotNumber = slotNum,
        timeRange = timeRange,
        isBreak = false
      )
    }

    val hasAnySlotLabel = allCols.any { it.slotNumber != null }
    val slotWidths = allCols.filter { it.slotNumber != null }.map { it.width }.sorted()
    val medianSlotWidth = slotWidths.getOrNull(slotWidths.size / 2) ?: 0f

    val classifiedCols = allCols.map { col ->
      val normalizedGridCol = col.gridColumnText.replace(Regex("\\s+"), "")
      val explicitBreak = BREAK_KEYWORD_REGEX.containsMatchIn(col.headerText) ||
        BREAK_KEYWORD_REGEX.containsMatchIn(col.gridColumnText) ||
        BREAK_KEYWORD_REGEX.containsMatchIn(normalizedGridCol)
      val narrowNonSlot = hasAnySlotLabel && col.slotNumber == null &&
        (col.width < medianSlotWidth * 0.7f || (col.timeRange != null && col.gridColumnText.isBlank()))
      val isBreak = explicitBreak || narrowNonSlot
      col.copy(isBreak = isBreak)
    }

    val classSlots = classifiedCols.filter { col ->
      !col.isBreak && (col.slotNumber != null || col.timeRange != null)
    }

    return classSlots to classifiedCols
  }

  private fun buildBorderlessColumnBounds(
    page: PdfPageData,
    headerTop: Float,
    gridTop: Float,
    dayColRight: Float,
    gridRight: Float
  ): List<Pair<Float, Float>> {
    val spans = page.textSpans
      .filter {
        !it.isVertical &&
          it.left >= dayColRight - 4f &&
          it.centerY in (headerTop - 2f)..(gridTop + 2f) &&
          (TIME_RANGE_REGEX.containsMatchIn(it.text) ||
            SLOT_LABEL_REGEX.containsMatchIn(it.text) ||
            BREAK_KEYWORD_REGEX.containsMatchIn(it.text))
      }
      .sortedBy { it.centerX }

    if (spans.isEmpty()) return emptyList()

    val xClusters = mutableListOf<MutableList<PdfTextSpan>>()
    for (s in spans) {
      val target = xClusters.lastOrNull()?.takeIf { cluster ->
        val cLeft = cluster.minOf { it.left }
        val cRight = cluster.maxOf { it.right }
        val overlap = min(cRight, s.right) - max(cLeft, s.left)
        overlap > 4f || abs(cluster.map { it.centerX }.average() - s.centerX) <= 22f
      }
      if (target != null) {
        target.add(s)
      } else {
        xClusters.add(mutableListOf(s))
      }
    }

    val centers = xClusters.map { cluster -> cluster.map { it.centerX }.average().toFloat() }.sorted()
    if (centers.isEmpty()) return emptyList()

    return centers.mapIndexed { idx, cx ->
      val left = if (idx == 0) dayColRight else (centers[idx - 1] + cx) * 0.5f
      val right = if (idx == centers.lastIndex) gridRight else (cx + centers[idx + 1]) * 0.5f
      left to right
    }
  }

  private fun hasVerticalGridDividers(
    page: PdfPageData,
    slotColumns: List<HeaderColumn>,
    gridTop: Float,
    gridBottom: Float
  ): Boolean {
    if (slotColumns.size < 2) return false
    var dividersFound = 0
    for (i in 0 until slotColumns.lastIndex) {
      val boundaryX = (slotColumns[i].right + slotColumns[i + 1].left) * 0.5f
      val hasLine = page.lines.any { line ->
        line.isVertical &&
          abs(line.centerX - boundaryX) <= 4.5f &&
          overlapLength(line.minY, line.maxY, gridTop, gridBottom) >= (gridBottom - gridTop) * 0.15f
      }
      if (hasLine) dividersFound++
    }
    return dividersFound > 0
  }

  private fun groupRowSlotsIntoCells(
    page: PdfPageData,
    dayRow: DayRow,
    slotColumns: List<HeaderColumn>,
    allHeaderCols: List<HeaderColumn>,
    hasGridVerticalLines: Boolean,
    dayColRight: Float
  ): List<IntRange> {
    val rowHeight = (dayRow.bottom - dayRow.top).coerceAtLeast(10f)
    val groups = mutableListOf<IntRange>()
    var i = 0

    while (i < slotColumns.size) {
      var end = i
      while (end + 1 < slotColumns.size) {
        val current = slotColumns[end]
        val next = slotColumns[end + 1]

        // Never merge across a physical break column.
        val hasBreakBetween = allHeaderCols.any { col ->
          col.isBreak && col.centerX > current.right - 2f && col.centerX < next.left + 2f
        }
        if (hasBreakBetween) break

        val boundaryX = (current.right + next.left) * 0.5f

        val hasVerticalDivider = page.lines.any { line ->
          line.isVertical &&
            abs(line.centerX - boundaryX) <= 4.5f &&
            overlapLength(line.minY, line.maxY, dayRow.top, dayRow.bottom) >= rowHeight * 0.45f
        }
        if (hasVerticalDivider) break

        val hasSpanningRect = page.rects.any { rect ->
          rect.height <= rowHeight * 1.6f &&
            rect.left >= dayColRight - 8f &&
            overlapLength(rect.top, rect.bottom, dayRow.top, dayRow.bottom) >= rowHeight * 0.5f &&
            rect.left <= current.centerX &&
            rect.right >= next.centerX &&
            allHeaderCols.none { col -> col.isBreak && col.centerX in rect.left..rect.right }
        }

        val hasSpanningText = page.textSpans.any { span ->
          !span.isVertical &&
            span.centerY in (dayRow.top - 2f)..(dayRow.bottom + 2f) &&
            span.left < boundaryX - 6f &&
            span.right > boundaryX + 6f
        }

        val bothHaveSeparateText = !hasSpanningRect && !hasSpanningText &&
          page.textSpans.any { span ->
            !span.isVertical &&
              span.centerY in (dayRow.top - 2f)..(dayRow.bottom + 2f) &&
              span.centerX in (current.left + 2f)..(boundaryX - 2f)
          } &&
          page.textSpans.any { span ->
            !span.isVertical &&
              span.centerY in (dayRow.top - 2f)..(dayRow.bottom + 2f) &&
              span.centerX in (boundaryX + 2f)..(next.right - 2f)
          }

        val shouldMerge = !bothHaveSeparateText && (hasSpanningRect || hasSpanningText || hasGridVerticalLines)
        if (!shouldMerge) break

        end++
      }
      groups.add(i..end)
      i = end + 1
    }

    return groups
  }

  private fun extractCellText(
    page: PdfPageData,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float
  ): String {
    val spans = page.textSpans
      .filter { span ->
        !span.isVertical &&
          span.centerX in (left - 2f)..(right + 2f) &&
          span.centerY in (top - 2f)..(bottom + 2f) &&
          !BREAK_KEYWORD_REGEX.matches(span.text.trim())
      }
      .sortedWith(compareBy<PdfTextSpan> { it.top }.thenBy { it.left })

    return joinLines(spans)
  }

  private fun joinLines(spans: List<PdfTextSpan>): String {
    if (spans.isEmpty()) return ""
    val lines = mutableListOf<MutableList<PdfTextSpan>>()
    for (s in spans) {
      val line = lines.lastOrNull()?.takeIf { existing ->
        abs(existing[0].centerY - s.centerY) <= max(3.5f, existing[0].fontSize * 0.55f)
      }
      if (line != null) {
        line.add(s)
      } else {
        lines.add(mutableListOf(s))
      }
    }

    val lineStrings = lines.map { line ->
      line.sortedBy { it.left }.joinToString(" ") { it.text.trim() }.trim()
    }.filter { it.isNotEmpty() }

    if (lineStrings.isEmpty()) return ""

    val sb = StringBuilder(lineStrings[0])
    for (idx in 1 until lineStrings.size) {
      val prev = sb.toString()
      val next = lineStrings[idx]
      // Preserve tight hyphenation after course codes like "26PHY111-\nIntroduction"
      val tightHyphen = prev.endsWith("-") && !prev.endsWith(" -") && next.firstOrNull()?.isLetterOrDigit() == true
      if (tightHyphen) {
        sb.append(next)
      } else {
        sb.append(' ').append(next)
      }
    }

    return sb.toString().replace(Regex("\\s+"), " ").trim()
  }

  internal fun parseTimeRange(match: MatchResult): TimetableSlot? {
    val sh = match.groupValues[1].toIntOrNull() ?: return null
    val sm = match.groupValues[2].toIntOrNull() ?: return null
    val sAmPm = match.groupValues[3].lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    val eh = match.groupValues[4].toIntOrNull() ?: return null
    val em = match.groupValues[5].toIntOrNull() ?: return null
    val eAmPm = match.groupValues[6].lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }

    if (sm !in 0..59 || em !in 0..59 || sh !in 0..23 || eh !in 0..23) return null

    fun to24(h: Int, amPm: String): Int {
      return when (amPm) {
        "am" -> if (h == 12) 0 else h
        "pm" -> if (h == 12) 12 else if (h < 12) h + 12 else h
        else -> h
      }
    }

    val endHour24: Int
    val startHour24: Int

    when {
      sAmPm != null && eAmPm != null -> {
        startHour24 = to24(sh, sAmPm)
        endHour24 = to24(eh, eAmPm)
      }
      eAmPm != null -> {
        endHour24 = to24(eh, eAmPm)
        if (eAmPm == "am") {
          startHour24 = to24(sh, "am")
        } else {
          // End is PM: choose AM vs PM for start so start < end and duration is shortest realistic class length.
          val candAm = to24(sh, "am")
          val candPm = to24(sh, "pm")
          val endMin = endHour24 * 60 + em
          val durAm = endMin - (candAm * 60 + sm)
          val durPm = endMin - (candPm * 60 + sm)
          startHour24 = when {
            durPm in 1..180 && (durAm !in 1..180 || durPm <= durAm) -> candPm
            durAm > 0 -> candAm
            else -> candPm
          }
        }
      }
      sAmPm != null -> {
        startHour24 = to24(sh, sAmPm)
        val candAm = to24(eh, "am")
        val candPm = to24(eh, "pm")
        val startMin = startHour24 * 60 + sm
        val durAm = (candAm * 60 + em) - startMin
        val durPm = (candPm * 60 + em) - startMin
        endHour24 = when {
          durAm in 1..180 -> candAm
          durPm > 0 -> candPm
          else -> candAm
        }
      }
      sh >= 13 || eh >= 13 -> {
        startHour24 = sh
        endHour24 = eh
      }
      else -> {
        // 12-hour format without am/pm suffix: college hours heuristic (7..12 AM/noon, 1..6 PM).
        val s24 = if (sh in 1..6) sh + 12 else sh
        var e24 = if (eh in 1..6) eh + 12 else eh
        if (e24 * 60 + em <= s24 * 60 + sm && eh < 12) {
          e24 = eh + 12
        }
        startHour24 = s24
        endHour24 = e24
      }
    }

    if (startHour24 !in 0..23 || endHour24 !in 0..23) return null
    val start = LocalTime.of(startHour24, sm)
    val end = LocalTime.of(endHour24, em)
    return if (start.isBefore(end)) TimetableSlot(start, end) else null
  }

  private fun normalizeSlotSequence(rawSlots: List<TimetableSlot>): List<TimetableSlot> {
    if (rawSlots.isEmpty()) return rawSlots
    val result = mutableListOf(rawSlots[0])
    for (i in 1 until rawSlots.size) {
      var s = rawSlots[i].start
      var e = rawSlots[i].end
      val prevEnd = result.last().end
      if (s.isBefore(prevEnd) && s.hour < 12) {
        s = s.plusHours(12)
        if (e.hour < 12) e = e.plusHours(12)
      }
      result.add(if (s.isBefore(e)) TimetableSlot(s, e) else rawSlots[i])
    }
    return result
  }

  private data class CourseTableExtractionResult(
    val courses: Map<String, CourseInfo>,
    val totalSummary: String?
  )

  private data class CourseHeaderColumns(
    val headerTop: Float,
    val headerBottom: Float,
    val codeRange: ClosedFloatingPointRange<Float>?,
    val nameRange: ClosedFloatingPointRange<Float>?,
    val ltpRange: ClosedFloatingPointRange<Float>?,
    val facultyRange: ClosedFloatingPointRange<Float>?,
    val assistingRange: ClosedFloatingPointRange<Float>?
  )

  private fun extractCourseTable(
    pages: List<PdfPageData>,
    gridPageIndex: Int,
    minYOnGridPage: Float,
    maxYOnGridPage: Float,
    allowSubsequentPages: Boolean,
    pagesWithGrids: Set<Int>
  ): CourseTableExtractionResult {
    val courses = linkedMapOf<String, CourseInfo>()
    var totalSummary: String? = null

    for (page in pages) {
      if (page.pageIndex < gridPageIndex) continue
      if (page.pageIndex > gridPageIndex) {
        if (!allowSubsequentPages || page.pageIndex in pagesWithGrids) break
      }

      val minY = if (page.pageIndex == gridPageIndex) minYOnGridPage else 0f
      val maxY = if (page.pageIndex == gridPageIndex) maxYOnGridPage else page.height

      val headerCols = findCourseHeaderColumns(page, minY, maxY) ?: continue
      val tableLines = page.lines.filter {
        it.isHorizontal &&
          it.centerY in (headerCols.headerBottom - 2f)..(maxY + 2f) &&
          (it.maxX - it.minX) >= 120f
      }
      val rowBoundsY = clusterValues(tableLines.map { it.centerY }, 2.5f).sorted()

      val belowSpans = page.textSpans.filter {
        !it.isVertical && it.centerY in (headerCols.headerBottom + 1f)..(maxY + 2f)
      }

      // Check for TOTAL summary row.
      val totalRowSpans = belowSpans.filter {
        it.text.trim().startsWith("TOTAL", ignoreCase = true)
      }
      if (totalRowSpans.isNotEmpty()) {
        val totalY = totalRowSpans[0].centerY
        val sameRow = belowSpans.filter { abs(it.centerY - totalY) <= 8f }.sortedBy { it.left }
        totalSummary = sameRow.joinToString(" | ") { it.text.trim() }
      }

      // Group spans into rows by horizontal divider pairs if available, else y-clustering with wrapped-line continuation.
      val rowGroups: List<List<PdfTextSpan>> = if (rowBoundsY.size >= 2) {
        val groups = mutableListOf<List<PdfTextSpan>>()
        for (i in 0 until rowBoundsY.lastIndex) {
          val rTop = rowBoundsY[i]
          val rBottom = rowBoundsY[i + 1]
          if (rBottom - rTop < 5f || rBottom - rTop > 80f) continue
          val rowSpans = belowSpans.filter { it.centerY in (rTop - 1f)..(rBottom + 1f) }
          if (rowSpans.isNotEmpty()) groups.add(rowSpans)
        }
        groups
      } else {
        val rawRows = clusterSpansByY(belowSpans, tolerance = 5.5f)
        val merged = mutableListOf<MutableList<PdfTextSpan>>()
        for (rawRow in rawRows) {
          val rowCode = headerCols.codeRange?.let { range ->
            rawRow.filter { it.centerX in range }
              .sortedBy { it.left }
              .joinToString(" ") { it.text }
              .trim()
              .trimEnd('*')
              .trim()
              .uppercase(Locale.ROOT)
          } ?: ""
          val rowJoined = rawRow.joinToString(" ") { it.text }
          val isTotalOrHeader = rowJoined.contains("TOTAL", ignoreCase = true) ||
            (rowJoined.contains("Course Code", ignoreCase = true) && rowJoined.contains("Course Name", ignoreCase = true))

          val prevRow = merged.lastOrNull()
          val prevBottom = prevRow?.maxOf { it.bottom } ?: 0f
          val currTop = rawRow.minOf { it.top }
          if (prevRow != null && !isTotalOrHeader && !COURSE_CODE_ONLY_REGEX.matches(rowCode) && currTop - prevBottom <= 16f) {
            prevRow.addAll(rawRow)
          } else {
            merged.add(rawRow.toMutableList())
          }
        }
        merged
      }

      for (rowSpans in rowGroups) {
        val rowJoined = rowSpans.joinToString(" ") { it.text }
        if (rowJoined.contains("TOTAL", ignoreCase = true)) continue
        if (rowJoined.contains("Course Code", ignoreCase = true) &&
          rowJoined.contains("Course Name", ignoreCase = true)
        ) continue

        fun textIn(range: ClosedFloatingPointRange<Float>?): String {
          if (range == null) return ""
          val matching = rowSpans
            .filter { it.centerX in range }
            .sortedWith(compareBy<PdfTextSpan> { it.top }.thenBy { it.left })
          return joinLines(matching)
        }

        val rawCode = textIn(headerCols.codeRange)
          .trim()
          .trimEnd('*')
          .trim()
          .uppercase(Locale.ROOT)
        if (!COURSE_CODE_ONLY_REGEX.matches(rawCode)) continue

        val rawName = textIn(headerCols.nameRange).trim()
        val rawLtp = textIn(headerCols.ltpRange).trim().takeIf { it.isNotEmpty() }
        val rawFaculty = textIn(headerCols.facultyRange)
        val rawAssisting = textIn(headerCols.assistingRange)

        val facultyList = buildList {
          addAll(splitFacultyNames(rawFaculty))
          addAll(splitFacultyNames(rawAssisting))
        }.distinct()

        courses[rawCode] = CourseInfo(
          code = rawCode,
          name = rawName.ifEmpty { rawCode },
          ltp = rawLtp,
          faculty = facultyList
        )
      }
    }

    return CourseTableExtractionResult(courses, totalSummary)
  }

  private fun findCourseHeaderColumns(
    page: PdfPageData,
    minY: Float,
    maxY: Float = page.height
  ): CourseHeaderColumns? {
    val candidateSpans = page.textSpans.filter { !it.isVertical && it.top >= minY && it.bottom <= maxY + 2f }
    val yClusters = clusterSpansByY(candidateSpans, tolerance = 4.5f)

    // Try single rows first, then pairs of adjacent rows (for wrapped headers like "Course\nCode").
    val candidateHeaderRowSets = buildList {
      for (i in yClusters.indices) {
        add(listOf(yClusters[i]))
      }
      for (i in 0 until yClusters.lastIndex) {
        val r1 = yClusters[i]
        val r2 = yClusters[i + 1]
        val gap = r2.minOf { it.top } - r1.maxOf { it.bottom }
        val r2HasCourseCode = r2.any { COURSE_CODE_ONLY_REGEX.matches(it.text.trim().uppercase(Locale.ROOT)) }
        if (gap in -4f..18f && !r2HasCourseCode) {
          add(listOf(r1, r2))
        }
      }
    }

    for (rowSet in candidateHeaderRowSets) {
      val allSpans = rowSet.flatten()
      val orderedSpans: List<PdfTextSpan> = if (rowSet.size == 1) {
        allSpans.sortedBy { it.left }
      } else {
        // Merge vertically stacked spans belonging to the same header column.
        val xGroups = mutableListOf<MutableList<PdfTextSpan>>()
        for (s in allSpans.sortedWith(compareBy<PdfTextSpan> { it.left }.thenBy { it.top })) {
          val group = xGroups.firstOrNull { g ->
            val gLeft = g.minOf { it.left }
            val gRight = g.maxOf { it.right }
            val gCenter = (gLeft + gRight) * 0.5f
            (min(gRight, s.right) - max(gLeft, s.left)) > -4f || abs(gCenter - s.centerX) <= 24f
          }
          if (group != null) group.add(s) else xGroups.add(mutableListOf(s))
        }
        xGroups.map { g ->
          val sortedG = g.sortedBy { it.top }
          PdfTextSpan(
            text = sortedG.joinToString(" ") { it.text.trim() },
            left = g.minOf { it.left },
            top = g.minOf { it.top },
            right = g.maxOf { it.right },
            bottom = g.maxOf { it.bottom },
            fontSize = g.maxOf { it.fontSize },
            isVertical = false
          )
        }.sortedBy { it.left }
      }

      val rowText = orderedSpans.joinToString(" ") { it.text }.lowercase(Locale.ROOT)

      val hasCodeHeader = rowText.contains("course code") || rowText.contains("subject code")
      val hasNameHeader = rowText.contains("course name") || rowText.contains("subject name") || rowText.contains("course title")
      val hasFacultyHeader = rowText.contains("faculty") || rowText.contains("instructor") || rowText.contains("staff")

      if ((hasCodeHeader && hasNameHeader) || (hasCodeHeader && hasFacultyHeader) || (hasNameHeader && hasFacultyHeader)) {
        val headerTop = orderedSpans.minOf { it.top }
        val headerBottom = orderedSpans.maxOf { it.bottom }

        // Look for vertical dividers crossing this header row to get exact column bounds.
        val vDividers = clusterValues(
          page.lines.filter {
            it.isVertical && overlapLength(it.minY, it.maxY, headerTop - 4f, headerBottom + 4f) >= 4f
          }.map { it.centerX },
          tolerance = 3.0f
        ).sorted()

        fun columnRangeFor(span: PdfTextSpan): ClosedFloatingPointRange<Float> {
          if (vDividers.size >= 2) {
            val leftDiv = vDividers.lastOrNull { it <= span.centerX + 2f } ?: 0f
            val rightDiv = vDividers.firstOrNull { it >= span.centerX - 2f } ?: page.width
            if (rightDiv > leftDiv + 8f) return leftDiv..rightDiv
          }
          val idx = orderedSpans.indexOf(span)
          val left = if (idx > 0) (orderedSpans[idx - 1].right + span.left) * 0.5f else 0f
          val right = if (idx < orderedSpans.lastIndex) (span.right + orderedSpans[idx + 1].left) * 0.5f else page.width
          return left..right
        }

        var codeRange: ClosedFloatingPointRange<Float>? = null
        var nameRange: ClosedFloatingPointRange<Float>? = null
        var ltpRange: ClosedFloatingPointRange<Float>? = null
        var facultyRange: ClosedFloatingPointRange<Float>? = null
        var assistingRange: ClosedFloatingPointRange<Float>? = null

        for (span in orderedSpans) {
          val t = span.text.lowercase(Locale.ROOT)
          when {
            (t.contains("course") || t.contains("subject")) && t.contains("code") -> codeRange = columnRangeFor(span)
            t == "code" && codeRange == null -> codeRange = columnRangeFor(span)
            (t.contains("course") || t.contains("subject")) && (t.contains("name") || t.contains("title")) -> nameRange = columnRangeFor(span)
            t.contains("l-t-p") || t == "ltp" -> ltpRange = columnRangeFor(span)
            t.contains("assisting") || t.contains("co-faculty") -> assistingRange = columnRangeFor(span)
            t.contains("faculty") || t.contains("instructor") || t.contains("staff") -> facultyRange = columnRangeFor(span)
          }
        }

        return CourseHeaderColumns(
          headerTop = headerTop,
          headerBottom = headerBottom,
          codeRange = codeRange,
          nameRange = nameRange,
          ltpRange = ltpRange,
          facultyRange = facultyRange,
          assistingRange = assistingRange
        )
      }
    }

    return null
  }

  private data class ChoiceOptionEntry(
    val token: String,
    val label: String
  )

  private fun mapCellTextToScheduleToken(
    rawText: String,
    courseMap: Map<String, CourseInfo>,
    subjects: MutableMap<String, Subject>,
    config: MutableMap<String, ConfigOption>,
    slots: MutableMap<String, Slot>,
    optionSignatureToSlotName: MutableMap<List<String>, String>,
    warnings: MutableList<String>
  ): String {
    val clean = rawText.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty() || FREE_CELL_REGEX.matches(clean)) {
      return "FREE"
    }

    // Check for multi-elective / multi-batch cells separated by "/", "|", or ";".
    if (clean.contains('/') || clean.contains('|') || clean.contains(';')) {
      val parts = clean.split(Regex("""\s*[/|;]\s*"""))
        .map { it.trim() }
        .filter { it.isNotEmpty() }

      if (parts.size >= 2) {
        val parsedChoices = parts.mapNotNull { part ->
          val strippedBatch = BATCH_PREFIX_REGEX.matchEntire(part)?.groupValues?.getOrNull(1)?.trim() ?: part
          parseCourseTokenOnly(strippedBatch, courseMap, subjects, warnings)?.let { token ->
            val key = token.removeSuffix("_LAB")
            val subjName = subjects[key]?.name ?: key
            val label = if (strippedBatch != part) part else "$key - $subjName"
            ChoiceOptionEntry(token = token, label = label)
          }
        }

        if (parsedChoices.size >= 2 && parsedChoices.size == parts.size) {
          val distinctChoices = parsedChoices.distinctBy { it.token }
          if (distinctChoices.size >= 2) {
            val signature = distinctChoices.map { it.token }
            val existingSlot = optionSignatureToSlotName[signature]
            if (existingSlot != null) return existingSlot

            val isBatch = parts.any { BATCH_PREFIX_REGEX.matches(it) }
            val index = config.size + 1
            val configKey = if (isBatch) "batch_$index" else "elective_$index"
            val configLabel = if (isBatch) "Batch $index" else "Elective $index"
            val slotName = "SLOT_${slots.size + 1}"

            config[configKey] = ConfigOption(
              label = configLabel,
              values = distinctChoices.map { ConfigValue(id = it.token, label = it.label) }
            )
            slots[slotName] = Slot(
              match = listOf(configKey),
              choices = distinctChoices.map { SlotChoice(pattern = listOf(it.token), value = it.token) }
            )
            optionSignatureToSlotName[signature] = slotName
            return slotName
          } else if (distinctChoices.size == 1) {
            return distinctChoices[0].token
          }
        }
      }
    }

    parseCourseTokenOnly(clean, courseMap, subjects, warnings)?.let { return it }

    // Non-course activity (Library, Sports, Counselling, etc.)
    val isLabActivity = LAB_INDICATOR_REGEX.containsMatchIn(clean)
    val baseName = if (isLabActivity) cleanCellCourseName(clean, stripLab = true).ifEmpty { clean } else clean
    var key = baseName.uppercase(Locale.ROOT)
      .replace(Regex("[^A-Z0-9]+"), "_")
      .trim('_')
      .ifEmpty { "ACTIVITY" }

    if (key.endsWith("_LAB")) {
      key = key.removeSuffix("_LAB").ifEmpty { "LAB_ACTIVITY" }
    }

    if (key !in subjects) {
      subjects[key] = Subject(
        name = baseName,
        code = "",
        faculty = emptyList(),
        shortName = generateShortName(baseName, key)
      )
    }

    return if (isLabActivity) "${key}_LAB" else key
  }

  private fun parseCourseTokenOnly(
    clean: String,
    courseMap: Map<String, CourseInfo>,
    subjects: MutableMap<String, Subject>,
    warnings: MutableList<String>
  ): String? {
    val codeMatch = COURSE_CODE_PREFIX_REGEX.matchEntire(clean)
      ?: COURSE_CODE_SPACE_REGEX.matchEntire(clean)

    if (codeMatch != null) {
      val code = codeMatch.groupValues[1].uppercase(Locale.ROOT)
      val rest = codeMatch.groupValues[2].trim()
      val courseInfo = courseMap[code]
      val isLab = LAB_INDICATOR_REGEX.containsMatchIn(rest) || (courseInfo?.isPureLabCourse == true)

      if (code !in subjects) {
        val cleanedName = cleanCellCourseName(rest, isLab)
        val resolvedName = courseInfo?.name ?: cleanedName.ifEmpty { code }
        subjects[code] = Subject(
          name = resolvedName,
          code = code,
          faculty = courseInfo?.faculty ?: emptyList(),
          shortName = generateShortName(resolvedName, code)
        )
        if (courseMap.isNotEmpty() && courseInfo == null) {
          warnings.add("Course $code was in schedule grid but not listed in course table.")
        }
      }

      return if (isLab) "${code}_LAB" else code
    }

    if (COURSE_CODE_ONLY_REGEX.matches(clean.uppercase(Locale.ROOT))) {
      val code = clean.uppercase(Locale.ROOT)
      val courseInfo = courseMap[code]
      val isLab = courseInfo?.isPureLabCourse == true
      if (code !in subjects) {
        subjects[code] = Subject(
          name = courseInfo?.name ?: code,
          code = code,
          faculty = courseInfo?.faculty ?: emptyList(),
          shortName = generateShortName(courseInfo?.name ?: code, code)
        )
        if (courseMap.isNotEmpty() && courseInfo == null) {
          warnings.add("Course $code was in schedule grid but not listed in course table.")
        }
      }
      return if (isLab) "${code}_LAB" else code
    }

    return null
  }

  private fun cleanCellCourseName(raw: String, stripLab: Boolean): String {
    var name = raw
      .replace(Regex("""\((?:BYOD|Online|Offline)\)""", RegexOption.IGNORE_CASE), "")
      .replace(Regex("""_Lab\d*""", RegexOption.IGNORE_CASE), "")
      .trim()

    if (stripLab) {
      name = name
        .replace(Regex("""\(\s*LAB\s*\d*\s*\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""(?:^|[-_\s]+)LAB\b.*$""", RegexOption.IGNORE_CASE), "")
        .trim()
    }

    return name.trim('-', '_', ' ')
  }

  private fun extractMetadata(
    page: PdfPageData,
    sectionTop: Float,
    gridTop: Float,
    totalSummary: String?
  ): PdfTimetableMetadata {
    val topSpans = page.textSpans
      .filter { !it.isVertical && it.top >= sectionTop - 2f && it.bottom <= gridTop + 4f }
      .sortedWith(compareBy<PdfTextSpan> { it.top }.thenBy { it.left })

    val lines = clusterSpansByY(topSpans, tolerance = 3.5f)
      .map { row -> row.sortedBy { it.left }.joinToString(" | ") { it.text.trim() } }

    var title: String? = null
    var department: String? = null
    var className: String? = null
    var semester: String? = null
    var venue: String? = null
    val advisors = mutableListOf<String>()

    for (line in lines) {
      val lower = line.lowercase(Locale.ROOT)
      if (title == null && (lower.contains("time table") || lower.contains("timetable"))) {
        title = line.replace(" | ", " ").trim()
        continue
      }
      for (part in line.split(" | ")) {
        val p = part.trim()
        val pLower = p.lowercase(Locale.ROOT)
        when {
          pLower.startsWith("dept") -> department = p.substringAfter(":").substringAfter(".").trim().ifEmpty { p }
          pLower.startsWith("class room") || pLower.contains("venue") ->
            venue = p.substringAfter(":").trim().ifEmpty { p }
          pLower.startsWith("class:") -> className = p.substringAfter(":").trim()
          pLower.startsWith("semester") -> semester = p.substringAfter("-").substringAfter(":").trim().ifEmpty { p }
          pLower.contains("advisor") || pLower.startsWith("1. name") || pLower.startsWith("2. name") ->
            advisors.add(p)
        }
      }
    }

    return PdfTimetableMetadata(
      title = title,
      department = department,
      className = className,
      semester = semester,
      venue = venue,
      advisors = advisors,
      totalSummary = totalSummary
    )
  }

  private fun splitFacultyNames(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return raw.split(Regex("[,;/\n]+"))
      .map { it.trim() }
      .filter { it.isNotEmpty() && it != "-" }
  }

  internal fun generateShortName(name: String, fallbackKey: String): String {
    val words = name.split(Regex("[\\s/&()-]+"))
      .map { it.trim() }
      .filter { it.isNotEmpty() }

    if (words.isEmpty()) return fallbackKey.take(6)
    if (words.size == 1) {
      return words[0].take(4).uppercase(Locale.ROOT)
    }

    val significant = words.filter { it.lowercase(Locale.ROOT) !in STOP_WORDS }
    val sourceWords = significant.ifEmpty { words }
    val initials = sourceWords.mapNotNull { w ->
      w.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
    }.joinToString("")

    return when {
      initials.length >= 2 -> initials.take(6)
      else -> words.first().take(4).uppercase(Locale.ROOT)
    }
  }

  private fun ensureUniqueShortNames(subjects: MutableMap<String, Subject>) {
    val used = mutableSetOf<String>()
    for ((key, subject) in subjects.toMap()) {
      var candidate = subject.shortName.ifEmpty { key.take(6) }
      if (candidate in used && subject.code.isNotEmpty()) {
        val codeSuffix = subject.code.takeLast(3)
        candidate = "${candidate.take(3)}$codeSuffix"
      }
      var counter = 2
      val base = candidate
      while (candidate in used) {
        candidate = "${base.take(4)}$counter"
        counter++
      }
      used.add(candidate)
      if (candidate != subject.shortName) {
        subjects[key] = subject.copy(shortName = candidate)
      }
    }
  }

  private fun clusterSpansByY(spans: List<PdfTextSpan>, tolerance: Float): List<List<PdfTextSpan>> {
    if (spans.isEmpty()) return emptyList()
    val sorted = spans.sortedBy { it.centerY }
    val groups = mutableListOf<MutableList<PdfTextSpan>>()
    for (s in sorted) {
      val group = groups.lastOrNull()?.takeIf { abs(it[0].centerY - s.centerY) <= tolerance }
      if (group != null) {
        group.add(s)
      } else {
        groups.add(mutableListOf(s))
      }
    }
    return groups
  }

  private fun clusterValues(values: List<Float>, tolerance: Float): List<Float> {
    if (values.isEmpty()) return emptyList()
    val sorted = values.sorted()
    val clusters = mutableListOf<MutableList<Float>>()
    for (v in sorted) {
      val cluster = clusters.lastOrNull()?.takeIf { abs(it.average().toFloat() - v) <= tolerance }
      if (cluster != null) {
        cluster.add(v)
      } else {
        clusters.add(mutableListOf(v))
      }
    }
    return clusters.map { it.average().toFloat() }
  }

  private fun overlapLength(aMin: Float, aMax: Float, bMin: Float, bMax: Float): Float {
    return (min(aMax, bMax) - max(aMin, bMin)).coerceAtLeast(0f)
  }
}
