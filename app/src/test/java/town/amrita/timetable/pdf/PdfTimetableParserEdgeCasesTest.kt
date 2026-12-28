package town.amrita.timetable.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import town.amrita.timetable.models.TimetableSlot
import town.amrita.timetable.models.buildTimetableDisplay
import town.amrita.timetable.models.validate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfTimetableParserEdgeCasesTest {

  @Test
  fun parseTimeRangeHandlesAmPmAnd24HourFormats() {
    fun parse(s: String): TimetableSlot? {
      val m = PdfTimetableParser.TIME_RANGE_REGEX.find(s) ?: return null
      return PdfTimetableParser.parseTimeRange(m)
    }

    assertEquals(TimetableSlot(LocalTime.of(8, 55), LocalTime.of(9, 45)), parse("08.55-09.45am"))
    assertEquals(TimetableSlot(LocalTime.of(11, 35), LocalTime.of(12, 25)), parse("11.35-12.25pm"))
    assertEquals(TimetableSlot(LocalTime.of(12, 25), LocalTime.of(13, 15)), parse("12.25-01.15pm"))
    assertEquals(TimetableSlot(LocalTime.of(14, 10), LocalTime.of(15, 0)), parse("02.10-03.00pm"))
    assertEquals(TimetableSlot(LocalTime.of(16, 0), LocalTime.of(16, 50)), parse("04.00-04.50pm"))
    assertEquals(TimetableSlot(LocalTime.of(8, 10), LocalTime.of(9, 0)), parse("8:10 - 9:00"))
    assertEquals(TimetableSlot(LocalTime.of(8, 10), LocalTime.of(9, 0)), parse("8:10 to 9:00"))
    assertEquals(TimetableSlot(LocalTime.of(14, 0), LocalTime.of(14, 50)), parse("14:00-14:50"))
    assertEquals(TimetableSlot(LocalTime.of(13, 15), LocalTime.of(14, 10)), parse("1:15-2:10"))
  }

  @Test
  fun parsesBorderless7SlotPdfWithMissingCourseTableAndEmitsWarning() {
    // Borderless page (no lines, no rects) with 3 weekdays and 7 slots + a break
    val spans = listOf(
      PdfTextSpan("Monday", 20f, 120f, 60f, 132f, 9f),
      PdfTextSpan("Tuesday", 20f, 160f, 62f, 172f, 9f),
      PdfTextSpan("Wednesday", 20f, 200f, 70f, 212f, 9f),

      // Headers
      PdfTextSpan("08:10-09:00", 100f, 80f, 160f, 92f, 8f),
      PdfTextSpan("09:00-09:50", 180f, 80f, 240f, 92f, 8f),
      PdfTextSpan("Break", 255f, 80f, 285f, 92f, 8f),
      PdfTextSpan("10:10-11:00", 300f, 80f, 360f, 92f, 8f),

      // Monday
      PdfTextSpan("23CSE101-Algorithms", 95f, 120f, 165f, 132f, 8f),
      PdfTextSpan("Free", 195f, 120f, 225f, 132f, 8f),
      PdfTextSpan("Library", 305f, 120f, 355f, 132f, 8f),

      // Tuesday (lab + missing course table entry)
      PdfTextSpan("23CSE102-Networks LAB", 95f, 160f, 165f, 172f, 8f),
      PdfTextSpan("23CSE101-Algorithms", 175f, 160f, 245f, 172f, 8f),
      PdfTextSpan("---", 320f, 160f, 340f, 172f, 8f),

      // Wednesday
      PdfTextSpan("23CSE101-Algorithms", 95f, 200f, 165f, 212f, 8f),
      PdfTextSpan("23CSE102-Networks LAB", 175f, 200f, 245f, 212f, 8f),
      PdfTextSpan("23CSE102-Networks LAB", 295f, 200f, 365f, 212f, 8f),

      // Course table for only 23CSE101 (23CSE102 intentionally omitted to test warning)
      PdfTextSpan("Course Code", 20f, 260f, 80f, 272f, 8f),
      PdfTextSpan("Course Name", 100f, 260f, 200f, 272f, 8f),
      PdfTextSpan("Faculty Name", 240f, 260f, 340f, 272f, 8f),

      PdfTextSpan("23CSE101", 20f, 280f, 70f, 292f, 8f),
      PdfTextSpan("Data Structures and Algorithms", 100f, 280f, 220f, 292f, 8f),
      PdfTextSpan("Dr. Alan Turing", 240f, 280f, 330f, 292f, 8f)
    )

    val page = PdfPageData(0, 500f, 400f, spans, emptyList(), emptyList())
    val result = PdfTimetableParser.parse(listOf(page))
    val tt = result.timetable

    assertEquals(emptyList<String>(), tt.validate())
    assertEquals(3, tt.slotTimes?.size)
    assertEquals(listOf("23CSE101", "FREE", "LIBRARY"), tt.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23CSE102_LAB", "23CSE101", "FREE"), tt.schedule[DayOfWeek.TUESDAY])
    assertEquals(listOf("23CSE101", "23CSE102_LAB", "23CSE102_LAB"), tt.schedule[DayOfWeek.WEDNESDAY])
    assertEquals(listOf("Dr. Alan Turing"), tt.subjects["23CSE101"]?.faculty)
    assertEquals("Networks", tt.subjects["23CSE102"]?.name)
    assertTrue(result.warnings.any { it.contains("23CSE102") })
  }

  @Test(expected = IllegalArgumentException::class)
  fun throwsOnEmptyPages() {
    PdfTimetableParser.parse(emptyList())
  }

  @Test(expected = IllegalArgumentException::class)
  fun throwsWhenNoTimetableGridFound() {
    val page = PdfPageData(
      0, 500f, 400f,
      listOf(PdfTextSpan("Random Document Title", 20f, 20f, 200f, 35f, 12f)),
      emptyList(), emptyList()
    )
    PdfTimetableParser.parse(listOf(page))
  }

  @Test
  fun handlesWrappedCourseHeadersTallDayRowsOuterRectsAndElectiveCells() {
    // Tall Tuesday row (height 80 vs 30), outer table rect + row background rect,
    // wrapped 2-line course table headers ("Course\nCode", "Course\nName", "Faculty\nName"),
    // multi-elective cell, and _LAB / (LAB) tokens.
    val spans = listOf(
      // Header
      PdfTextSpan("Slot 1", 110f, 40f, 180f, 52f, 8f),
      PdfTextSpan("08:55-09:45am", 105f, 54f, 185f, 64f, 8f),
      PdfTextSpan("Slot 2", 210f, 40f, 280f, 52f, 8f),
      PdfTextSpan("09:45-10:35am", 205f, 54f, 285f, 64f, 8f),
      PdfTextSpan("10:35-10:45am", 300f, 54f, 330f, 64f, 7f), // narrow break column
      PdfTextSpan("Slot 3", 360f, 40f, 430f, 52f, 8f),
      PdfTextSpan("10:45-11:35am", 355f, 54f, 435f, 64f, 8f),

      // Days
      PdfTextSpan("Monday", 20f, 79f, 70f, 91f, 9f),
      PdfTextSpan("Tuesday", 20f, 134f, 70f, 146f, 9f),
      PdfTextSpan("Wednesday", 20f, 189f, 80f, 201f, 9f),

      // Monday cells
      PdfTextSpan("23CSE311-AI / 23CSE312-ML", 102f, 79f, 192f, 91f, 7.5f),
      PdfTextSpan("23CSE101_LAB", 205f, 79f, 285f, 91f, 8f),
      PdfTextSpan("Library", 360f, 79f, 420f, 91f, 8f),

      // Break vertical text stacked
      PdfTextSpan("B R E A K", 312f, 120f, 322f, 160f, 8f),

      // Tuesday tall row (y=100..180): text near top and near bottom!
      PdfTextSpan("23CSE311-AI / 23CSE312-ML", 102f, 108f, 192f, 118f, 7.5f),
      PdfTextSpan("23CSE101 (LAB)", 205f, 160f, 285f, 172f, 8f),
      PdfTextSpan("23CSE102-Networks", 345f, 134f, 445f, 146f, 8f),

      // Wednesday
      PdfTextSpan("23CSE102-Networks", 102f, 189f, 192f, 201f, 8f),
      PdfTextSpan("Free", 225f, 189f, 265f, 201f, 8f),
      PdfTextSpan("23CSE101-LAB", 355f, 189f, 435f, 201f, 8f),

      // Wrapped 2-line course table header (borderless)
      PdfTextSpan("Course", 20f, 240f, 65f, 250f, 8f),
      PdfTextSpan("Code", 22f, 252f, 62f, 262f, 8f),
      PdfTextSpan("Course", 110f, 240f, 160f, 250f, 8f),
      PdfTextSpan("Name", 112f, 252f, 158f, 262f, 8f),
      PdfTextSpan("Faculty", 280f, 240f, 330f, 250f, 8f),
      PdfTextSpan("Name", 282f, 252f, 328f, 262f, 8f),

      // Course rows (including a wrapped 2-line borderless course name)
      PdfTextSpan("23CSE311*", 20f, 275f, 70f, 285f, 8f),
      PdfTextSpan("Artificial Intelligence and", 110f, 275f, 240f, 285f, 8f),
      PdfTextSpan("Expert Systems", 110f, 287f, 200f, 297f, 8f),
      PdfTextSpan("Dr. Ada Lovelace", 280f, 275f, 370f, 285f, 8f),

      PdfTextSpan("23CSE312", 20f, 305f, 70f, 315f, 8f),
      PdfTextSpan("Machine Learning", 110f, 305f, 210f, 315f, 8f),
      PdfTextSpan("Dr. Geoffrey Hinton", 280f, 305f, 390f, 315f, 8f)
    )

    val lines = listOf(
      // Horizontal lines (Monday: 70..100, Tuesday: 100..180, Wednesday: 180..210)
      PdfLineSegment(15f, 36f, 450f, 36f),
      PdfLineSegment(15f, 70f, 450f, 70f),
      PdfLineSegment(15f, 100f, 450f, 100f),
      PdfLineSegment(15f, 180f, 450f, 180f),
      PdfLineSegment(15f, 210f, 450f, 210f),

      // Vertical lines
      PdfLineSegment(95f, 36f, 95f, 210f),
      PdfLineSegment(198f, 36f, 198f, 210f),
      PdfLineSegment(295f, 36f, 295f, 210f),
      PdfLineSegment(338f, 36f, 338f, 210f),
      PdfLineSegment(450f, 36f, 450f, 210f)
    )

    // Giant outer rect + whole-row background rect (must NOT cause merging!)
    val rects = listOf(
      PdfCellRect(15f, 36f, 450f, 210f),
      PdfCellRect(15f, 70f, 450f, 100f)
    )

    val page = PdfPageData(0, 500f, 400f, spans, lines, rects)
    val result = PdfTimetableParser.parse(listOf(page))
    val tt = result.timetable

    assertEquals(emptyList<String>(), tt.validate())
    assertEquals(3, tt.slotTimes?.size)

    // Wrapped course name & header
    assertEquals("Artificial Intelligence and Expert Systems", tt.subjects["23CSE311"]?.name)
    assertEquals(listOf("Dr. Ada Lovelace"), tt.subjects["23CSE311"]?.faculty)
    assertEquals("Machine Learning", tt.subjects["23CSE312"]?.name)

    // _LAB / (LAB) tokens should NOT name subject "LAB"
    assertEquals("23CSE101", tt.subjects["23CSE101"]?.name)
    assertEquals("23CSE101", tt.subjects["23CSE101"]?.code)

    // Multi-elective slot generated and shared between Monday slot 1 & Tuesday slot 1
    assertEquals(1, tt.config.size)
    assertEquals(1, tt.slots.size)
    val slotKey = tt.slots.keys.first()
    val configKey = tt.config.keys.first()

    assertEquals(listOf(slotKey, "23CSE101_LAB", "LIBRARY"), tt.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf(slotKey, "23CSE101_LAB", "23CSE102"), tt.schedule[DayOfWeek.TUESDAY])
    assertEquals(listOf("23CSE102", "FREE", "23CSE101_LAB"), tt.schedule[DayOfWeek.WEDNESDAY])

    // Display with selected elective vs null config
    val monAll = buildTimetableDisplay(DayOfWeek.MONDAY, tt, showFreePeriods = true, config = null)
    assertTrue(monAll[0].subject.shortName.contains("/"))

    val monPicked = buildTimetableDisplay(DayOfWeek.MONDAY, tt, showFreePeriods = true, config = mapOf(configKey to "23CSE312"))
    assertEquals("Machine Learning", monPicked[0].subject.name)
  }

  @Test
  fun extractsMultiPageAndRotatedPdfViaRealPdfBox() {
    val context = RuntimeEnvironment.getApplication()
    PdfGeometryExtractor.init(context)
    val pdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        // Page 1: Portrait MediaBox (595 x 842) with rotation = 90 -> rotated landscape (842 x 595)
        val page1 = PDPage(PDRectangle(595f, 842f))
        page1.rotation = 90
        doc.addPage(page1)

        PDPageContentStream(doc, page1).use { cs ->
          // For rotation=90: topDown(x, y) comes from pdfX = y, pdfY = x.
          fun tdLine(x1: Float, y1: Float, x2: Float, y2: Float) {
            cs.moveTo(y1, x1)
            cs.lineTo(y2, x2)
            cs.stroke()
          }
          // Horizontal lines (headerTop=60, gridTop=100, Mon=100..140, Tue=140..180, Wed=180..220)
          tdLine(40f, 60f, 520f, 60f)
          tdLine(40f, 100f, 520f, 100f)
          tdLine(40f, 140f, 520f, 140f)
          tdLine(40f, 180f, 520f, 180f)
          tdLine(40f, 220f, 520f, 220f)

          // Vertical dividers
          tdLine(130f, 60f, 130f, 220f)
          tdLine(260f, 60f, 260f, 220f)
          tdLine(390f, 60f, 390f, 220f)
          tdLine(520f, 60f, 520f, 220f)

          // Text rotated 90 deg CCW in raw PDF space so it is horizontal on screen after 90 deg CW page rotation
          fun tdText(x: Float, y: Float, text: String) {
            cs.beginText()
            cs.setFont(PDType1Font.HELVETICA, 9f)
            cs.setTextMatrix(com.tom_roush.pdfbox.util.Matrix(0f, 1f, -1f, 0f, y, x))
            cs.showText(text)
            cs.endText()
          }

          tdText(145f, 76f, "Slot 1")
          tdText(145f, 90f, "08:10-09:00")
          tdText(275f, 76f, "Slot 2")
          tdText(275f, 90f, "09:00-09:50")
          tdText(405f, 76f, "Slot 3")
          tdText(405f, 90f, "09:50-10:40")

          tdText(50f, 124f, "Monday")
          tdText(145f, 124f, "23CSE101-AI")
          tdText(275f, 124f, "23CSE102-ML")
          tdText(405f, 124f, "Library")

          tdText(50f, 164f, "Tuesday")
          tdText(145f, 164f, "23CSE102-ML")
          tdText(275f, 164f, "Free")
          tdText(405f, 164f, "23CSE101-AI")

          tdText(50f, 204f, "Wednesday")
          tdText(145f, 204f, "Library")
          tdText(275f, 204f, "23CSE101-AI")
          tdText(405f, 204f, "23CSE102-ML")
        }

        // Page 2: Course table on a separate page!
        val page2 = PDPage(PDRectangle.A4)
        doc.addPage(page2)
        PDPageContentStream(doc, page2).use { cs ->
          fun p2Text(x: Float, yTopDown: Float, text: String) {
            cs.beginText()
            cs.setFont(PDType1Font.HELVETICA, 9f)
            cs.newLineAtOffset(x, page2.mediaBox.height - yTopDown)
            cs.showText(text)
            cs.endText()
          }
          p2Text(40f, 80f, "Course Code")
          p2Text(140f, 80f, "Course Name")
          p2Text(360f, 80f, "Faculty Name")

          p2Text(40f, 110f, "23CSE101")
          p2Text(140f, 110f, "Artificial Intelligence")
          p2Text(360f, 110f, "Dr. Alan Turing")

          p2Text(40f, 135f, "23CSE102")
          p2Text(140f, 135f, "Machine Learning")
          p2Text(360f, 135f, "Dr. Grace Hopper")
        }

        doc.save(out)
      }
      out.toByteArray()
    }

    val pages = PdfGeometryExtractor.extractPages(ByteArrayInputStream(pdfBytes), context)
    assertEquals(2, pages.size)

    val result = PdfTimetableParser.parse(pages)
    val tt = result.timetable
    assertEquals(emptyList<String>(), tt.validate())
    assertEquals(3, tt.slotTimes?.size)
    assertEquals(listOf("23CSE101", "23CSE102", "LIBRARY"), tt.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23CSE102", "FREE", "23CSE101"), tt.schedule[DayOfWeek.TUESDAY])
    assertEquals(listOf("LIBRARY", "23CSE101", "23CSE102"), tt.schedule[DayOfWeek.WEDNESDAY])
    assertEquals("Artificial Intelligence", tt.subjects["23CSE101"]?.name)
    assertEquals(listOf("Dr. Alan Turing"), tt.subjects["23CSE101"]?.faculty)
    assertEquals("Machine Learning", tt.subjects["23CSE102"]?.name)
    assertEquals(listOf("Dr. Grace Hopper"), tt.subjects["23CSE102"]?.faculty)
  }

  @Test
  fun extracts270RotatedAndCroppedPdfViaRealPdfBox() {
    val context = RuntimeEnvironment.getApplication()
    PdfGeometryExtractor.init(context)
    val pdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        // Page with non-zero cropBox and rotation = 270
        val page = PDPage(PDRectangle(595f, 842f))
        val crop = PDRectangle(40f, 60f, 480f, 700f) // lowerLeft=(40,60), width=480, height=700
        page.cropBox = crop
        page.rotation = 270
        doc.addPage(page)

        PDPageContentStream(doc, page).use { cs ->
          // For rotation=270:
          // topDown(x, y): x = crop.height - (pdfY - crop.lowerLeftY), y = crop.width - (pdfX - crop.lowerLeftX)
          // Inverse: pdfX = crop.lowerLeftX + crop.width - y, pdfY = crop.lowerLeftY + crop.height - x
          fun tdLine(x1: Float, y1: Float, x2: Float, y2: Float) {
            cs.moveTo(crop.lowerLeftX + crop.width - y1, crop.lowerLeftY + crop.height - x1)
            cs.lineTo(crop.lowerLeftX + crop.width - y2, crop.lowerLeftY + crop.height - x2)
            cs.stroke()
          }
          tdLine(40f, 60f, 520f, 60f)
          tdLine(40f, 100f, 520f, 100f)
          tdLine(40f, 140f, 520f, 140f)
          tdLine(40f, 180f, 520f, 180f)
          tdLine(40f, 220f, 520f, 220f)

          tdLine(130f, 60f, 130f, 220f)
          tdLine(260f, 60f, 260f, 220f)
          tdLine(390f, 60f, 390f, 220f)
          tdLine(520f, 60f, 520f, 220f)

          // For rotation=270, screen-horizontal text advances in -Y_pdf, with ascent in +X_pdf -> Matrix(0, -1, 1, 0)
          fun tdText(x: Float, y: Float, text: String) {
            cs.beginText()
            cs.setFont(PDType1Font.HELVETICA, 9f)
            cs.setTextMatrix(
              com.tom_roush.pdfbox.util.Matrix(
                0f, -1f, 1f, 0f,
                crop.lowerLeftX + crop.width - y,
                crop.lowerLeftY + crop.height - x
              )
            )
            cs.showText(text)
            cs.endText()
          }

          tdText(145f, 76f, "Slot 1")
          tdText(145f, 90f, "08:10-09:00")
          tdText(275f, 76f, "Slot 2")
          tdText(275f, 90f, "09:00-09:50")
          tdText(405f, 76f, "Slot 3")
          tdText(405f, 90f, "09:50-10:40")

          tdText(50f, 124f, "Monday")
          tdText(145f, 124f, "23CSE101-AI")
          tdText(275f, 124f, "23CSE102-ML")
          tdText(405f, 124f, "Library")

          tdText(50f, 164f, "Tuesday")
          tdText(145f, 164f, "23CSE102-ML")
          tdText(275f, 164f, "Free")
          tdText(405f, 164f, "23CSE101-AI")

          tdText(50f, 204f, "Wednesday")
          tdText(145f, 204f, "Library")
          tdText(275f, 204f, "23CSE101-AI")
          tdText(405f, 204f, "23CSE102-ML")
        }

        doc.save(out)
      }
      out.toByteArray()
    }

    val pages = PdfGeometryExtractor.extractPages(ByteArrayInputStream(pdfBytes), context)
    val result = PdfTimetableParser.parse(pages)
    val tt = result.timetable
    assertEquals(emptyList<String>(), tt.validate())
    assertEquals(3, tt.slotTimes?.size)
    assertEquals(listOf("23CSE101", "23CSE102", "LIBRARY"), tt.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23CSE102", "FREE", "23CSE101"), tt.schedule[DayOfWeek.TUESDAY])
    assertEquals(listOf("LIBRARY", "23CSE101", "23CSE102"), tt.schedule[DayOfWeek.WEDNESDAY])
  }

  @Test
  fun parsesTransposedTimetableWithMergedVerticalLabAndBreakRow() {
    val lines = listOf(
      // Horizontal lines for header + 4 rows (Slot 1, Slot 2, Break, Slot 3)
      PdfLineSegment(40f, 60f, 520f, 60f),
      PdfLineSegment(40f, 95f, 520f, 95f),
      // Missing horizontal line between Slot 1 & Slot 2 in Monday column (x: 130..260) -> merged lab!
      PdfLineSegment(40f, 135f, 130f, 135f),
      PdfLineSegment(260f, 135f, 520f, 135f),
      PdfLineSegment(40f, 175f, 520f, 175f),
      PdfLineSegment(40f, 200f, 520f, 200f),
      PdfLineSegment(40f, 240f, 520f, 240f),

      // Vertical column dividers
      PdfLineSegment(130f, 60f, 130f, 240f),
      PdfLineSegment(260f, 60f, 260f, 240f),
      PdfLineSegment(390f, 60f, 390f, 240f),
      PdfLineSegment(520f, 60f, 520f, 240f)
    )

    val spans = listOf(
      // Day columns across the top
      PdfTextSpan("Monday", 160f, 70f, 230f, 84f, 9f),
      PdfTextSpan("Tuesday", 290f, 70f, 360f, 84f, 9f),
      PdfTextSpan("Wednesday", 415f, 70f, 495f, 84f, 9f),

      // Slot rows down the left
      PdfTextSpan("Slot 1 08:10-09:00", 45f, 108f, 125f, 122f, 8f),
      PdfTextSpan("Slot 2 09:00-09:50", 45f, 148f, 125f, 162f, 8f),
      PdfTextSpan("Short Break", 45f, 182f, 125f, 194f, 8f),
      PdfTextSpan("Slot 3 10:00-10:50", 45f, 212f, 125f, 226f, 8f),

      // Monday: vertically merged 2-slot lab across Slot 1..2, then 23CSE101 in Slot 3
      PdfTextSpan("23CSE181-Lab", 155f, 126f, 235f, 142f, 9f),
      PdfTextSpan("23CSE101-AI", 155f, 212f, 235f, 226f, 9f),

      // Tuesday: separate classes in Slot 1, 2, 3
      PdfTextSpan("23CSE101-AI", 285f, 108f, 365f, 122f, 9f),
      PdfTextSpan("23CSE102-ML", 285f, 148f, 365f, 162f, 9f),
      PdfTextSpan("Library", 295f, 212f, 355f, 226f, 9f),

      // Wednesday
      PdfTextSpan("23CSE102-ML", 415f, 108f, 495f, 122f, 9f),
      PdfTextSpan("Free", 435f, 148f, 475f, 162f, 9f),
      PdfTextSpan("23CSE101-AI", 415f, 212f, 495f, 226f, 9f),

      // Course table below
      PdfTextSpan("Course Code", 45f, 270f, 115f, 282f, 8f),
      PdfTextSpan("Course Name", 140f, 270f, 230f, 282f, 8f),
      PdfTextSpan("Faculty Name", 340f, 270f, 430f, 282f, 8f),

      PdfTextSpan("23CSE101", 45f, 295f, 105f, 307f, 8f),
      PdfTextSpan("Artificial Intelligence", 140f, 295f, 260f, 307f, 8f),
      PdfTextSpan("Dr. Turing", 340f, 295f, 410f, 307f, 8f),

      PdfTextSpan("23CSE102", 45f, 315f, 105f, 327f, 8f),
      PdfTextSpan("Machine Learning", 140f, 315f, 250f, 327f, 8f),
      PdfTextSpan("Dr. Hopper", 340f, 315f, 410f, 327f, 8f),

      PdfTextSpan("23CSE181", 45f, 335f, 105f, 347f, 8f),
      PdfTextSpan("AI Lab", 140f, 335f, 200f, 347f, 8f),
      PdfTextSpan("Dr. Turing", 340f, 335f, 410f, 347f, 8f)
    )

    val page = PdfPageData(0, 600f, 800f, spans, lines, emptyList())
    val result = PdfTimetableParser.parse(listOf(page))
    val tt = result.timetable

    assertEquals(emptyList<String>(), tt.validate())
    assertEquals(3, tt.slotTimes?.size)
    assertEquals(listOf("23CSE181_LAB", "23CSE181_LAB", "23CSE101"), tt.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23CSE101", "23CSE102", "LIBRARY"), tt.schedule[DayOfWeek.TUESDAY])
    assertEquals(listOf("23CSE102", "FREE", "23CSE101"), tt.schedule[DayOfWeek.WEDNESDAY])
  }

  @Test
  fun parsesMultiSectionPdfAcrossPagesAndSamePage() {
    // Page 0 has TWO stacked sections (CSE-A and CSE-B), Page 1 has a third section (CSE-C)
    val page0 = PdfPageData(
      pageIndex = 0,
      width = 600f,
      height = 840f,
      textSpans = listOf(
        // Section 1: CSE-A
        PdfTextSpan("Class: B. Tech. CSE-A", 40f, 25f, 200f, 38f, 9f),
        PdfTextSpan("Slot 1 08:10-09:00", 145f, 55f, 240f, 75f, 8f),
        PdfTextSpan("Slot 2 09:00-09:50", 275f, 55f, 370f, 75f, 8f),
        PdfTextSpan("Monday", 45f, 95f, 110f, 108f, 9f),
        PdfTextSpan("23CSE101", 160f, 95f, 225f, 108f, 9f),
        PdfTextSpan("23CSE102", 290f, 95f, 355f, 108f, 9f),
        PdfTextSpan("Tuesday", 45f, 125f, 110f, 138f, 9f),
        PdfTextSpan("23CSE102", 160f, 125f, 225f, 138f, 9f),
        PdfTextSpan("Free", 295f, 125f, 345f, 138f, 9f),
        PdfTextSpan("Wednesday", 45f, 155f, 115f, 168f, 9f),
        PdfTextSpan("Library", 165f, 155f, 220f, 168f, 9f),
        PdfTextSpan("23CSE101", 290f, 155f, 355f, 168f, 9f),

        // Section 2: CSE-B (below y = 400)
        PdfTextSpan("Class: B. Tech. CSE-B", 40f, 415f, 200f, 428f, 9f),
        PdfTextSpan("Slot 1 08:10-09:00", 145f, 445f, 240f, 465f, 8f),
        PdfTextSpan("Slot 2 09:00-09:50", 275f, 445f, 370f, 465f, 8f),
        PdfTextSpan("Monday", 45f, 485f, 110f, 498f, 9f),
        PdfTextSpan("23MAT101", 160f, 485f, 225f, 498f, 9f),
        PdfTextSpan("23PHY101", 290f, 485f, 355f, 498f, 9f),
        PdfTextSpan("Tuesday", 45f, 515f, 110f, 528f, 9f),
        PdfTextSpan("23PHY101", 160f, 515f, 225f, 528f, 9f),
        PdfTextSpan("23MAT101", 290f, 515f, 355f, 528f, 9f),
        PdfTextSpan("Wednesday", 45f, 545f, 115f, 558f, 9f),
        PdfTextSpan("Sports", 165f, 545f, 220f, 558f, 9f),
        PdfTextSpan("23MAT101", 290f, 545f, 355f, 558f, 9f)
      ),
      lines = emptyList(),
      rects = emptyList()
    )

    val page1 = PdfPageData(
      pageIndex = 1,
      width = 600f,
      height = 840f,
      textSpans = listOf(
        PdfTextSpan("Class: B. Tech. CSE-C", 40f, 25f, 200f, 38f, 9f),
        PdfTextSpan("Slot 1 08:10-09:00", 145f, 55f, 240f, 75f, 8f),
        PdfTextSpan("Slot 2 09:00-09:50", 275f, 55f, 370f, 75f, 8f),
        PdfTextSpan("Monday", 45f, 95f, 110f, 108f, 9f),
        PdfTextSpan("23ECE101", 160f, 95f, 225f, 108f, 9f),
        PdfTextSpan("23ECE102", 290f, 95f, 355f, 108f, 9f),
        PdfTextSpan("Tuesday", 45f, 125f, 110f, 138f, 9f),
        PdfTextSpan("Free", 165f, 125f, 220f, 138f, 9f),
        PdfTextSpan("23ECE101", 290f, 125f, 355f, 138f, 9f),
        PdfTextSpan("Wednesday", 45f, 155f, 115f, 168f, 9f),
        PdfTextSpan("23ECE102", 160f, 155f, 225f, 168f, 9f),
        PdfTextSpan("Library", 295f, 155f, 350f, 168f, 9f)
      ),
      lines = emptyList(),
      rects = emptyList()
    )

    val sections = PdfTimetableParser.parseAllSections(listOf(page0, page1))
    assertEquals(3, sections.size)
    assertEquals("B. Tech. CSE-A", sections[0].label)
    assertEquals("B. Tech. CSE-B", sections[1].label)
    assertEquals("B. Tech. CSE-C", sections[2].label)

    assertEquals(listOf("23CSE101", "23CSE102"), sections[0].result.timetable.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23MAT101", "23PHY101"), sections[1].result.timetable.schedule[DayOfWeek.MONDAY])
    assertEquals(listOf("23ECE101", "23ECE102"), sections[2].result.timetable.schedule[DayOfWeek.MONDAY])
  }

  @Test
  fun triggersOcrFallbackOnImageOnlyPdfAndParsesSchedule() {
    val context = RuntimeEnvironment.getApplication()
    PdfGeometryExtractor.init(context)
    // Generate a real PDF with zero embedded text (simulating a scanned/image-only PDF)
    val emptyTextPdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        doc.addPage(PDPage(PDRectangle.A4))
        doc.save(out)
      }
      out.toByteArray()
    }

    val pages = PdfGeometryExtractor.extractPagesFromBytes(
      pdfBytes = emptyTextPdfBytes,
      context = context,
      ocrProvider = { pageIndex, _, _ ->
        assertEquals(0, pageIndex)
        listOf(
          PdfTextSpan("Slot 1 08:10-09:00", 140f, 60f, 230f, 75f, 9f),
          PdfTextSpan("Slot 2 09:00-09:50", 260f, 60f, 350f, 75f, 9f),
          PdfTextSpan("Monday", 40f, 100f, 105f, 115f, 9f),
          PdfTextSpan("23CSE101", 155f, 100f, 215f, 115f, 9f),
          PdfTextSpan("23CSE102", 275f, 100f, 335f, 115f, 9f),
          PdfTextSpan("Tuesday", 40f, 130f, 105f, 145f, 9f),
          PdfTextSpan("23CSE102", 155f, 130f, 215f, 145f, 9f),
          PdfTextSpan("Free", 280f, 130f, 330f, 145f, 9f),
          PdfTextSpan("Wednesday", 40f, 160f, 110f, 175f, 9f),
          PdfTextSpan("Library", 160f, 160f, 215f, 175f, 9f),
          PdfTextSpan("23CSE101", 275f, 160f, 335f, 175f, 9f)
        )
      }
    )

    assertEquals(1, pages.size)
    assertTrue(pages[0].usedOcr)

    val result = PdfTimetableParser.parse(pages)
    assertEquals(emptyList<String>(), result.timetable.validate())
    assertEquals(listOf("23CSE101", "23CSE102"), result.timetable.schedule[DayOfWeek.MONDAY])
  }
}
