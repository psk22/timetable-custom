package town.amrita.timetable

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import town.amrita.timetable.models.LAB_SLOTS
import town.amrita.timetable.models.SLOTS
import town.amrita.timetable.models.Subject
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.TimetableSlot
import town.amrita.timetable.models.buildTimetableDisplay
import town.amrita.timetable.models.updateTimes
import town.amrita.timetable.models.validate
import town.amrita.timetable.utils.TimetableSourceType
import town.amrita.timetable.utils.hasPdfSignature
import town.amrita.timetable.utils.normalizedJsonFileName
import town.amrita.timetable.utils.parseTimetableBytes
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimetableDisplayAndFileUtilsTest {

  @Test
  fun legacy7SlotTimetableUsesLegacySlotsAndLabMerging() {
    val tt = Timetable(
      subjects = mapOf(
        "CS101" to Subject("Algorithms", "CS101", emptyList(), "ALG"),
        "CS102" to Subject("Networks Lab", "CS102", emptyList(), "NWL")
      ),
      schedule = mapOf(
        DayOfWeek.MONDAY to listOf("CS102_LAB", "CS102_LAB", "CS102_LAB", "CS101", "FREE", "CS102_LAB", "CS102_LAB")
      )
    )

    val entries = buildTimetableDisplay(DayOfWeek.MONDAY, tt, showFreePeriods = false, config = null)
    assertEquals(3, entries.size)
    assertTrue(entries[0].lab)
    assertEquals(LAB_SLOTS[0], entries[0].slot)
    assertEquals(0, entries[0].start)
    assertEquals(2, entries[0].end)

    assertFalse(entries[1].lab)
    assertEquals(SLOTS[3], entries[1].slot)

    assertTrue(entries[2].lab)
    assertEquals(LAB_SLOTS[2], entries[2].slot)
    assertEquals(5, entries[2].start)
    assertEquals(6, entries[2].end)
  }

  @Test
  fun shorterScheduleListDoesNotThrowIndexOutOfBounds() {
    val tt = Timetable(
      subjects = mapOf("CS101" to Subject("Algorithms", "CS101", emptyList(), "ALG")),
      schedule = mapOf(DayOfWeek.MONDAY to listOf("CS101", "FREE"))
    )
    val entries = buildTimetableDisplay(DayOfWeek.MONDAY, tt, showFreePeriods = true, config = null)
    assertEquals(2, entries.size)
  }

  @Test
  fun subjectDefaultShortNameHandlesDoubleSpacesSafely() {
    val json = """
      {
        "subjects": {
          "CS101": { "name": "Object  Oriented   Programming", "code": "CS101", "faculty": [] }
        },
        "schedule": {
          "Monday": ["CS101", "FREE", "FREE", "FREE", "FREE", "FREE", "FREE"]
        }
      }
    """.trimIndent()

    val tt = Json.decodeFromString(Timetable.serializer(), json)
    assertEquals("OOP", tt.subjects["CS101"]?.shortName)
    assertEquals(emptyList<String>(), tt.validate())
  }

  @Test
  fun validatesSlotTimesBoundsAndLengthMismatch() {
    val invalidRange = Timetable(
      subjects = mapOf("A" to Subject("Alpha", "A", emptyList(), "A")),
      schedule = mapOf(DayOfWeek.MONDAY to listOf("A")),
      slotTimes = listOf(TimetableSlot(LocalTime.of(10, 0), LocalTime.of(9, 0)))
    )
    assertTrue(invalidRange.validate().any { it.contains("invalid time range") })

    val mismatch = Timetable(
      subjects = mapOf("A" to Subject("Alpha", "A", emptyList(), "A")),
      schedule = mapOf(DayOfWeek.MONDAY to listOf("A", "FREE")),
      slotTimes = listOf(TimetableSlot(LocalTime.of(9, 0), LocalTime.of(10, 0)))
    )
    assertTrue(mismatch.validate().any { it.contains("Expected 1 periods, found 2") })
  }

  @Test
  fun fileUtilsDetectsPdfSignatureAndNormalizesNamesAndUpdateTimes() {
    assertTrue(hasPdfSignature("%PDF-1.7\n...".toByteArray()))
    assertTrue(hasPdfSignature(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "%PDF-1.5".toByteArray()))
    assertFalse(hasPdfSignature("{\"subjects\":{}}".toByteArray()))
    assertFalse(hasPdfSignature(ByteArray(0)))

    assertEquals("Master TT.json", normalizedJsonFileName("Master TT.pdf"))
    assertEquals("Master TT.json", normalizedJsonFileName("Master TT.PDF"))
    assertEquals("my_tt.json", normalizedJsonFileName("my_tt.json"))
    assertEquals("local_timetable.json", normalizedJsonFileName("   "))

    val pdfFile = listOf(
      File("../Master TT_CSE(QC)_II SEM.pdf"),
      File("Master TT_CSE(QC)_II SEM.pdf"),
      File("c:/Avv/p.projects/timethetable/Master TT_CSE(QC)_II SEM.pdf")
    ).first { it.exists() }

    val context = RuntimeEnvironment.getApplication()
    val loadedFromPdf = parseTimetableBytes(pdfFile.readBytes(), isPdfHint = false, context = context)
    assertEquals(TimetableSourceType.PDF, loadedFromPdf.sourceType)
    assertEquals(8, loadedFromPdf.timetable.slotTimes?.size)
    assertTrue(loadedFromPdf.timetable.updateTimes().contains(LocalTime.of(16, 50)))

    val loadedFromConvertedJson = parseTimetableBytes(
      loadedFromPdf.jsonString.toByteArray(Charsets.UTF_8),
      isPdfHint = false,
      context = context
    )
    assertEquals(TimetableSourceType.JSON, loadedFromConvertedJson.sourceType)
    assertEquals(loadedFromPdf.timetable, loadedFromConvertedJson.timetable)

    // UTF-8 BOM JSON should still parse cleanly
    val bomJson = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
      loadedFromPdf.jsonString.toByteArray(Charsets.UTF_8)
    val loadedFromBomJson = parseTimetableBytes(bomJson, isPdfHint = false, context = context)
    assertEquals(TimetableSourceType.JSON, loadedFromBomJson.sourceType)
    assertEquals(loadedFromPdf.timetable, loadedFromBomJson.timetable)
  }

  @Test
  fun dayOfWeekSerializerSurvivesNonEnglishLocale() {
    val previous = Locale.getDefault()
    try {
      Locale.setDefault(Locale.FRENCH)
      val tt = Timetable(
        subjects = mapOf("CS101" to Subject("Algorithms", "CS101", emptyList(), "ALG")),
        schedule = mapOf(DayOfWeek.MONDAY to listOf("CS101"))
      )
      val encoded = Json.encodeToString(Timetable.serializer(), tt)
      assertTrue(encoded.contains("Monday"))
      val decoded = Json.decodeFromString(Timetable.serializer(), encoded)
      assertEquals(tt, decoded)
    } finally {
      Locale.setDefault(previous)
    }
  }
}
