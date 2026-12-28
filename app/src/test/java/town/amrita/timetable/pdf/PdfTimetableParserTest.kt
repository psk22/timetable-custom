package town.amrita.timetable.pdf

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.TimetableSlot
import town.amrita.timetable.models.buildTimetableDisplay
import town.amrita.timetable.models.validate
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.serialization.json.Json

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfTimetableParserTest {

  private fun findExamplePdf(): File {
    val candidates = listOf(
      File("../Master TT_CSE(QC)_II SEM.pdf"),
      File("Master TT_CSE(QC)_II SEM.pdf"),
      File("c:/Avv/p.projects/timethetable/Master TT_CSE(QC)_II SEM.pdf")
    )
    return candidates.firstOrNull { it.exists() }
      ?: error("Could not locate Master TT_CSE(QC)_II SEM.pdf from ${File(".").absolutePath}")
  }

  @Test
  fun parsesExampleMasterTimetablePdfAccurately() {
    val context = RuntimeEnvironment.getApplication()
    val pdfFile = findExamplePdf()
    val pages = pdfFile.inputStream().use { input ->
      PdfGeometryExtractor.extractPages(input, context)
    }

    assertEquals(1, pages.size)

    val result = PdfTimetableParser.parse(pages)
    val tt = result.timetable

    // Must pass Timetable.validate() with zero errors
    assertEquals(emptyList<String>(), tt.validate())

    // Must round-trip through JSON serialization cleanly
    val decoded = Json.decodeFromString(Timetable.serializer(), result.jsonString)
    assertEquals(tt, decoded)

    // Metadata checks
    assertEquals("Master Time Table CSE(QC) II Semester", result.metadata.title)
    assertEquals("CSE", result.metadata.department)
    assertEquals("A113", result.metadata.venue)
    assertTrue(result.metadata.totalSummary?.contains("29 hrs") == true)

    // 8 slot times parsed accurately
    assertEquals(
      listOf(
        TimetableSlot(LocalTime.of(8, 55), LocalTime.of(9, 45)),
        TimetableSlot(LocalTime.of(9, 45), LocalTime.of(10, 35)),
        TimetableSlot(LocalTime.of(10, 45), LocalTime.of(11, 35)),
        TimetableSlot(LocalTime.of(11, 35), LocalTime.of(12, 25)),
        TimetableSlot(LocalTime.of(12, 25), LocalTime.of(13, 15)),
        TimetableSlot(LocalTime.of(14, 10), LocalTime.of(15, 0)),
        TimetableSlot(LocalTime.of(15, 10), LocalTime.of(16, 0)),
        TimetableSlot(LocalTime.of(16, 0), LocalTime.of(16, 50))
      ),
      tt.slotTimes
    )

    // Course table subjects and faculty checks
    val eee = tt.subjects["26EEE111"]
    assertNotNull(eee)
    assertEquals("Introduction to Electrical and Electronics Engineering", eee?.name)
    assertEquals(listOf("Dr. Kamesh Sonti"), eee?.faculty)

    val csqLab = tt.subjects["26CSQ182"]
    assertNotNull(csqLab)
    assertEquals("Object Oriented Programming Lab", csqLab?.name)
    assertEquals(listOf("Ms. Yalamala Baby Sushma", "Dr. Gayathri Parasa"), csqLab?.faculty)

    val eceLab = tt.subjects["26ECE182"]
    assertNotNull(eceLab)
    assertEquals(listOf("Dr. Gampa V P Chandra Sekhar Yadav", "Mr. G Sivaprasad"), eceLab?.faculty)

    // Schedule checks for all 5 days & all 8 slots (including merged cells!)
    assertEquals(
      listOf("26PHY111", "26EEE111", "26CSQ111", "26ECE111", "22ADM111", "LIBRARY", "SPORTS", "SPORTS"),
      tt.schedule[DayOfWeek.MONDAY]
    )
    assertEquals(
      listOf("26EEE111", "22ADM111", "26ECE111", "26MAT113", "COUNSELLING", "23MEE115_LAB", "23MEE115_LAB", "23MEE115_LAB"),
      tt.schedule[DayOfWeek.TUESDAY]
    )
    assertEquals(
      listOf("26ECE111", "26MAT113", "26CSQ111", "26PHY111", "LIBRARY", "LIBRARY", "26EEE111_LAB", "26EEE111_LAB"),
      tt.schedule[DayOfWeek.WEDNESDAY]
    )
    assertEquals(
      listOf("26MAT113_LAB", "26MAT113_LAB", "26ECE182_LAB", "26ECE182_LAB", "26ECE182_LAB", "26CSQ111", "SPORTS", "SPORTS"),
      tt.schedule[DayOfWeek.THURSDAY]
    )
    assertEquals(
      listOf("26CSQ182_LAB", "26CSQ182_LAB", "26MAT113", "26PHY111", "22ADM111_LAB", "COUNSELLING", "SPORTS", "SPORTS"),
      tt.schedule[DayOfWeek.FRIDAY]
    )

    // Display merging verification
    val thuDisplay = buildTimetableDisplay(DayOfWeek.THURSDAY, tt, showFreePeriods = true, config = null)
    assertEquals(5, thuDisplay.size)
    assertTrue(thuDisplay[0].lab)
    assertEquals(0, thuDisplay[0].start)
    assertEquals(1, thuDisplay[0].end)
    assertEquals(TimetableSlot(LocalTime.of(8, 55), LocalTime.of(10, 35)), thuDisplay[0].slot)

    assertTrue(thuDisplay[1].lab)
    assertEquals(2, thuDisplay[1].start)
    assertEquals(4, thuDisplay[1].end)
    assertEquals(TimetableSlot(LocalTime.of(10, 45), LocalTime.of(13, 15)), thuDisplay[1].slot)

    val tueDisplay = buildTimetableDisplay(DayOfWeek.TUESDAY, tt, showFreePeriods = true, config = null)
    assertEquals(6, tueDisplay.size)
    val tueLab = tueDisplay.last()
    assertTrue(tueLab.lab)
    assertEquals(5, tueLab.start)
    assertEquals(7, tueLab.end)
    assertEquals(TimetableSlot(LocalTime.of(14, 10), LocalTime.of(16, 50)), tueLab.slot)
  }
}
