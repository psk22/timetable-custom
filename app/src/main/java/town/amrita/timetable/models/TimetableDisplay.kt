package town.amrita.timetable.models

import kotlinx.serialization.Serializable
import town.amrita.timetable.utils.LocalTimeSerializer
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class TimetableDisplayEntry(
  val subject: Subject,
  val slot: TimetableSlot,
  val start: Int,
  val end: Int,
  val lab: Boolean
)

@Serializable
data class TimetableSlot(
  @Serializable(with = LocalTimeSerializer::class) val start: LocalTime,
  @Serializable(with = LocalTimeSerializer::class) val end: LocalTime
) {
  fun containsTime(time: LocalTime): Boolean {
    return time in start..<end
  }

  override fun toString(): String {
    val formatter = DateTimeFormatter.ofPattern("h:mm")
    return "${formatter.format(start)}-${formatter.format(end)}"
  }
}

val SLOTS: List<TimetableSlot> = listOf(
  TimetableSlot(LocalTime.of(8, 10), LocalTime.of(9, 0)),
  TimetableSlot(LocalTime.of(9, 0), LocalTime.of(9, 50)),
  TimetableSlot(LocalTime.of(9, 50), LocalTime.of(10, 40)),
  TimetableSlot(LocalTime.of(11, 0), LocalTime.of(11, 50)),
  TimetableSlot(LocalTime.of(11, 50), LocalTime.of(12, 40)),
  TimetableSlot(LocalTime.of(14, 0), LocalTime.of(14, 50)),
  TimetableSlot(LocalTime.of(14, 50), LocalTime.of(15, 40)),
)

val LAB_SLOTS: List<TimetableSlot> = listOf(
  TimetableSlot(LocalTime.of(8, 10), LocalTime.of(10, 25)),
  TimetableSlot(LocalTime.of(10, 50), LocalTime.of(13, 5)),
  TimetableSlot(LocalTime.of(13, 25), LocalTime.of(15, 40))
)

val UPDATE_TIMES: List<LocalTime>
  get() =
    ((SLOTS + LAB_SLOTS).map { it.start } + listOf(
      LocalTime.of(10, 25),
      LocalTime.of(10, 40),
      LocalTime.of(12, 40),
      LocalTime.of(13, 5),
      LocalTime.of(15, 40)
    )).sorted()

fun Timetable?.updateTimes(): List<LocalTime> {
  val customSlots = this?.slotTimes?.takeIf { it.isNotEmpty() } ?: return UPDATE_TIMES
  return (customSlots.flatMap { listOf(it.start, it.end) }).distinct().sorted()
}

fun buildTimetableDisplay(
  day: DayOfWeek,
  timetable: Timetable,
  showFreePeriods: Boolean = true,
  config: Map<String, String>?
): List<TimetableDisplayEntry> {
  val rawSchedule = timetable.schedule[day] ?: return emptyList()
  val effectiveSlots = timetable.slotTimes?.takeIf { it.isNotEmpty() } ?: SLOTS
  val useCustomSlots = !timetable.slotTimes.isNullOrEmpty() || rawSchedule.size != SLOTS.size

  val times: MutableList<TimetableDisplayEntry> = mutableListOf()

  val resolveCache = when (config) {
    null -> timetable.allPossibleValues
    else -> timetable.slots.mapValues { (_, slot) -> listOf(slot.resolve(config)) }
  }

  val daySchedule = rawSchedule.map { x ->
    resolveCache.getOrElse(x) { listOf(x) }
  }

  fun resolveSubject(name: String): Subject {
    return when (val trimmed = name.removeSuffix("_LAB")) {
      "FREE" -> Subject.FREE
      in timetable.subjects -> timetable.subjects[trimmed] ?: Subject.UNKNOWN
      else -> Subject.UNKNOWN
    }
  }

  var i = 0
  while (i < daySchedule.size && i < effectiveSlots.size) {
    val resolved = daySchedule[i]
    val hasLabTag =
      resolved.any { it != "FREE" } &&
        resolved.all { it.endsWith("_LAB") || it == "FREE" }

    val isLab: Boolean
    val offset: Int
    val slot: TimetableSlot

    if (!useCustomSlots && daySchedule.size == 7) {
      isLab = hasLabTag && when (i) {
        0 -> i + 2 < daySchedule.size && resolved == daySchedule[1] && daySchedule[1] == daySchedule[2]
        3, 5 -> i + 1 < daySchedule.size && resolved == daySchedule[i + 1]
        else -> false
      }
      offset = if (isLab) {
        if (i == 0) 3 else 2
      } else {
        1
      }
      slot = if (isLab) {
        when (i) {
          0 -> LAB_SLOTS[0]
          3 -> LAB_SLOTS[1]
          5 -> LAB_SLOTS[2]
          else -> effectiveSlots[i]
        }
      } else {
        effectiveSlots[i]
      }
    } else {
      isLab = hasLabTag
      var runLength = 1
      if (isLab) {
        while (
          i + runLength < daySchedule.size &&
          i + runLength < effectiveSlots.size &&
          daySchedule[i + runLength] == resolved
        ) {
          runLength++
        }
      }
      offset = runLength
      slot = if (offset > 1) {
        TimetableSlot(effectiveSlots[i].start, effectiveSlots[i + offset - 1].end)
      } else {
        effectiveSlots[i]
      }
    }

    val subject = when {
      resolved.size > 1 -> {
        val subjects = resolved.map { resolveSubject(it) }
        val displayName = subjects.joinToString(" / ") { it.shortName }
        Subject(displayName, subjects.joinToString(" / ") { it.code }, emptyList(), displayName)
      }
      else -> resolveSubject(resolved[0])
    }

    if (showFreePeriods || subject != Subject.FREE) {
      times.add(
        TimetableDisplayEntry(
          subject,
          slot,
          i,
          i + offset - 1,
          isLab
        )
      )
    }

    i += offset
  }

  return times
}