package town.amrita.timetable.utils

import android.annotation.SuppressLint
import android.app.Activity.MODE_PRIVATE
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.glance.appwidget.updateAll
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.widgetConfig
import town.amrita.timetable.pdf.PdfGeometryExtractor
import town.amrita.timetable.pdf.PdfSectionResult
import town.amrita.timetable.pdf.PdfTimetableMetadata
import town.amrita.timetable.pdf.PdfTimetableParser
import town.amrita.timetable.registry.RegistryService
import town.amrita.timetable.registry.TimetableSpec
import town.amrita.timetable.widget.TimetableAppWidget
import java.io.ByteArrayInputStream

enum class TimetableSourceType {
  JSON,
  PDF
}

data class LoadedTimetable(
  val timetable: Timetable,
  val sourceType: TimetableSourceType,
  val metadata: PdfTimetableMetadata? = null,
  val warnings: List<String> = emptyList(),
  val jsonString: String,
  val sections: List<PdfSectionResult> = emptyList()
) {
  fun selectSection(index: Int): LoadedTimetable {
    val section = sections.getOrNull(index) ?: return this
    return copy(
      timetable = section.result.timetable,
      metadata = section.result.metadata,
      warnings = section.result.warnings,
      jsonString = section.result.jsonString
    )
  }
}

private val prettyJson = Json {
  prettyPrint = true
}

internal fun hasPdfSignature(bytes: ByteArray): Boolean {
  if (bytes.size < 5) return false
  // Allow optional UTF-8 BOM or leading whitespace before %PDF-
  val limit = minOf(bytes.size - 5, 64)
  for (i in 0..limit) {
    if (
      bytes[i] == '%'.code.toByte() &&
      bytes[i + 1] == 'P'.code.toByte() &&
      bytes[i + 2] == 'D'.code.toByte() &&
      bytes[i + 3] == 'F'.code.toByte() &&
      bytes[i + 4] == '-'.code.toByte()
    ) {
      return true
    }
  }
  return false
}

internal fun parseTimetableBytes(
  bytes: ByteArray,
  isPdfHint: Boolean,
  context: Context? = null
): LoadedTimetable {
  val isPdf = hasPdfSignature(bytes) || isPdfHint
  return if (isPdf) {
    val pages = PdfGeometryExtractor.extractPagesFromBytes(bytes, context)
    val sections = PdfTimetableParser.parseAllSections(pages)
    val primary = sections.first().result
    LoadedTimetable(
      timetable = primary.timetable,
      sourceType = TimetableSourceType.PDF,
      metadata = primary.metadata,
      warnings = primary.warnings,
      jsonString = primary.jsonString,
      sections = sections
    )
  } else {
    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    val timetable = Json.decodeFromString(Timetable.serializer(), text)
    val normalizedJson = prettyJson.encodeToString(Timetable.serializer(), timetable)
    LoadedTimetable(
      timetable = timetable,
      sourceType = TimetableSourceType.JSON,
      metadata = null,
      warnings = emptyList(),
      jsonString = normalizedJson
    )
  }
}

fun normalizedJsonFileName(displayName: String): String {
  val stripped = displayName
    .removeSuffix(".json")
    .removeSuffix(".JSON")
    .removeSuffix(".pdf")
    .removeSuffix(".PDF")
    .trim()
    .ifEmpty { "local_timetable" }
  return "$stripped.json"
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun Context.saveLocalTimetable(
  displayName: String,
  timetable: Timetable,
  config: Map<String, String>
) {
  val targetFileName = normalizedJsonFileName(displayName)
  openFileOutput(targetFileName, MODE_PRIVATE).use { out ->
    Json.encodeToStream(timetable, out)
  }

  this.widgetConfig.updateData {
    it.copy(
      file = targetFileName,
      isLocal = true,
      electiveChoices = config
    )
  }

  TimetableAppWidget().updateAll(this)
}

suspend fun Context.updateTimetableFromUri(uri: Uri, config: Map<String, String>) {
  val displayName = getDisplayName(uri)
  val loaded = loadTimetableFromUri(uri)
  saveLocalTimetable(displayName, loaded.timetable, config)
}

@SuppressLint("Range")
fun Context.getDisplayName(uri: Uri): String {
  try {
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      if (cursor.moveToFirst()) {
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0) {
          val displayName = cursor.getString(idx)
          if (!displayName.isNullOrBlank()) return displayName
        }
      }
    }
  } catch (e: Exception) {
    Log.e("Timetable", e.stackTraceToString())
  }

  return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    ?: "⚠️ Unknown File Name"
}

fun Context.loadTimetableFromUri(uri: Uri): LoadedTimetable {
  val displayName = getDisplayName(uri)
  val mimeType = contentResolver.getType(uri)
  val isPdfHint = (mimeType?.contains("pdf", ignoreCase = true) == true) ||
    displayName.endsWith(".pdf", ignoreCase = true)

  val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
    ?: throw IllegalStateException("Could not open selected file")

  if (bytes.isEmpty()) {
    throw IllegalArgumentException("Selected file is empty")
  }

  return parseTimetableBytes(bytes, isPdfHint = isPdfHint, context = this)
}

fun Context.getFileContent(uri: Uri): Timetable {
  return loadTimetableFromUri(uri).timetable
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun Context.updateTimetableFromRegistry(
  spec: TimetableSpec,
  config: Map<String, String>,
  useCurrentConfig: Boolean
) {
  val newTT = RegistryService.instance.getTimetable(spec)
  this.openFileOutput("$spec.json", MODE_PRIVATE).use { out ->
    Json.encodeToStream(newTT, out)
  }

  this.widgetConfig.updateData {
    it.copy(
      file = spec.toString(),
      isLocal = false,
      electiveChoices = if (useCurrentConfig) it.electiveChoices else config
    )
  }

  TimetableAppWidget().updateAll(this)
}
