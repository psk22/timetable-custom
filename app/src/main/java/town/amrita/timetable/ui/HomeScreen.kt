package town.amrita.timetable.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.glance.appwidget.GlanceAppWidgetManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import town.amrita.timetable.BuildConfig
import town.amrita.timetable.models.DEFAULT_CONFIG
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.widgetConfig
import town.amrita.timetable.registry.TimetableSpec
import town.amrita.timetable.ui.components.LocalSnackbarState
import town.amrita.timetable.ui.components.TimetablePreview
import town.amrita.timetable.utils.TODAY
import town.amrita.timetable.utils.updateTimetableFromRegistry
import town.amrita.timetable.widget.Sizes
import town.amrita.timetable.widget.TimetableAppWidget
import town.amrita.timetable.widget.TimetableWidgetReceiver
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(
  ExperimentalMaterial3Api::class,
  ExperimentalMaterial3ExpressiveApi::class,
  ExperimentalSerializationApi::class
)
@Composable
fun HomeScreen(
  goToRegistry: () -> Unit = {},
  goToLocalPicker: () -> Unit = {}
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }
  val config by context.widgetConfig.data.collectAsState(DEFAULT_CONFIG)

  var hasWidget by remember { mutableStateOf(true) }
  var timetable by remember { mutableStateOf<Timetable?>(null) }
  var isLoadingTimetable by remember { mutableStateOf(false) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var selectedDay by remember { mutableStateOf(TODAY) }
  var timetableExpanded by remember { mutableStateOf(false) }
  var aboutExpanded by remember { mutableStateOf(false) }
  var updateStatus by remember { mutableStateOf("Tap Check to look for updates") }
  var isCheckingUpdates by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    hasWidget = runCatching {
      GlanceAppWidgetManager(context).getGlanceIds(TimetableAppWidget::class.java).isNotEmpty()
    }.getOrDefault(false)
  }

  LaunchedEffect(config.file) {
    val fileKey = config.file
    if (fileKey == null) {
      timetable = null
      loadError = null
      isLoadingTimetable = false
      return@LaunchedEffect
    }

    isLoadingTimetable = true
    loadError = null
    try {
      val loaded = withContext(Dispatchers.IO) {
        context.openFileInput("${fileKey.removeSuffix(".json")}.json").use { stream ->
          Json.decodeFromStream<Timetable>(stream)
        }
      }
      timetable = loaded
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      timetable = null
      loadError = e.message ?: "Failed to load timetable"
    } finally {
      isLoadingTimetable = false
    }
  }

  val activeLabel = remember(config.file, config.isLocal) {
    val fileKey = config.file ?: return@remember "None selected"
    if (config.isLocal) {
      fileKey.removeSuffix(".json")
    } else {
      runCatching {
        val spec = TimetableSpec.fromString(fileKey)
        "${spec.year}, ${spec.section}, ${spec.semester}"
      }.getOrElse { fileKey.removeSuffix(".json") }
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    topBar = {
      TopAppBar(
        title = { Text("Timetable", style = MaterialTheme.typography.titleLarge) },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        windowInsets = TopAppBarDefaults.windowInsets.add(WindowInsets(left = 8.dp, right = 8.dp)),
        actions = LocalGlobalActions.current
      )
    },
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
  ) { innerPadding ->
    CompositionLocalProvider(LocalSnackbarState provides snackbarHostState) {
      Column(
        modifier = Modifier
          .padding(innerPadding)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        if (!hasWidget) {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "Add home screen\nwidget",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
              )
              Button(
                onClick = {
                  scope.launch {
                    val manager = GlanceAppWidgetManager(context)
                    val pinned = manager.requestPinGlanceAppWidget(
                      TimetableWidgetReceiver::class.java,
                      TimetableAppWidget(),
                      Sizes.BEEG
                    )
                    if (pinned) {
                      hasWidget = true
                    } else {
                      snackbarHostState.showSnackbar("Place the Timetable widget from your launcher")
                    }
                  }
                },
                colors = ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.18f),
                  contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
              ) {
                Text("Add widget")
              }
            }
          }
        }

        // Your Timetable expandable card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { timetableExpanded = !timetableExpanded }
                .padding(horizontal = 20.dp, vertical = 16.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
              ) {
                Text(
                  text = "Your Timetable",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Medium
                )
                Text(
                  text = activeLabel,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              ExpandChevronIcon(expanded = timetableExpanded)
            }

            AnimatedVisibility(visible = timetableExpanded) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                when {
                  isLoadingTimetable -> {
                    Box(
                      modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                      contentAlignment = Alignment.Center
                    ) {
                      CircularWavyProgressIndicator()
                    }
                  }

                  loadError != null -> {
                    Text(
                      text = "⚠️ $loadError",
                      color = MaterialTheme.colorScheme.error,
                      style = MaterialTheme.typography.bodyMedium,
                      modifier = Modifier.padding(horizontal = 8.dp)
                    )
                  }

                  timetable != null -> {
                    TimetablePreview(
                      modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp),
                      timetable = timetable,
                      day = selectedDay,
                      dayChanged = { selectedDay = it },
                      config = config.electiveChoices,
                      horizontalPadding = 8.dp
                    )
                  }

                  else -> {
                    Text(
                      text = "No timetable loaded yet.",
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 8.dp)
                    )
                  }
                }
              }
            }
          }
        }

        // Upload PDF / JSON card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = goToLocalPicker)
        ) {
          Box(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
          ) {
            Text(
              text = "Upload PDF / JSON",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Medium
            )
          }
        }

        // Browse more timetables card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = goToRegistry)
        ) {
          Box(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
          ) {
            Text(
              text = "Browse more timetables",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Medium
            )
          }
        }

        // Timetable updates card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(
              modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
              verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
              Text(
                text = "Timetable updates",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
              )
              Text(
                text = if (config.isLocal && config.file != null) {
                  "Local file • Tap Check to refresh"
                } else {
                  updateStatus
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            FilledTonalButton(
              enabled = !isCheckingUpdates,
              onClick = {
                scope.launch {
                  val fileKey = config.file
                  val nowLabel = DateTimeFormatter.ofPattern("dd MMM, h:mm a")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.now())
                  if (fileKey == null || config.isLocal) {
                    updateStatus = "Local file • $nowLabel"
                    snackbarHostState.showSnackbar("Local timetables do not auto-sync from registry")
                    return@launch
                  }
                  isCheckingUpdates = true
                  try {
                    val spec = TimetableSpec.fromString(fileKey)
                    withContext(Dispatchers.IO) {
                      context.updateTimetableFromRegistry(spec, config.electiveChoices, useCurrentConfig = true)
                    }
                    updateStatus = "Up to date • $nowLabel"
                  } catch (_: Exception) {
                    updateStatus = "Last check failed • $nowLabel"
                  } finally {
                    isCheckingUpdates = false
                  }
                }
              }
            ) {
              Text(if (isCheckingUpdates) "..." else "Check")
            }
          }
        }

        Spacer(Modifier.height(4.dp))

        Text(
          text = "About",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(horizontal = 4.dp)
        )

        // ASEB Timetable version card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { aboutExpanded = !aboutExpanded }
                .padding(horizontal = 20.dp, vertical = 16.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = "ASEB Timetable",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Medium
                )
                Text(
                  text = "Version ${BuildConfig.VERSION_NAME} ${BuildConfig.FLAVOR}",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              ExpandChevronIcon(expanded = aboutExpanded)
            }

            AnimatedVisibility(visible = aboutExpanded) {
              Column(
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Text(
                  text = "Built by amrita.town",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                  text = "GitHub: amritadottown/timetable",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.clickable {
                    context.startActivity(
                      Intent(Intent.ACTION_VIEW, "https://github.com/amritadottown/timetable".toUri())
                    )
                  }
                )
              }
            }
          }
        }

        // ASEB Timetable on the web card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .clickable {
              context.startActivity(Intent(Intent.ACTION_VIEW, "https://amrita.town".toUri()))
            }
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "ASEB Timetable on the web",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
              )
              ExternalLinkIcon(color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
              text = "Useful utilities, ICS feed and more",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        // Join the WhatsApp community card
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier
            .fillMaxWidth()
            .clickable {
              context.startActivity(
                Intent(
                  Intent.ACTION_VIEW,
                  "https://chat.whatsapp.com/Grt1OenGQna40QhKFxYz3n?mode=r_t".toUri()
                )
              )
            }
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "Join the WhatsApp community",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
              )
              ExternalLinkIcon(color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
              text = "Get help, share feedback and follow updates",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ExpandChevronIcon(expanded: Boolean) {
  val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
  val circleBg = MaterialTheme.colorScheme.surfaceContainerHighest
  val strokeColor = MaterialTheme.colorScheme.onSurfaceVariant
  Surface(
    shape = RoundedCornerShape(50),
    color = circleBg,
    modifier = Modifier.size(28.dp)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Canvas(
        modifier = Modifier
          .size(14.dp)
          .rotate(rotation)
      ) {
        val path = Path().apply {
          moveTo(size.width * 0.2f, size.height * 0.35f)
          lineTo(size.width * 0.5f, size.height * 0.65f)
          lineTo(size.width * 0.8f, size.height * 0.35f)
        }
        drawPath(
          path = path,
          color = strokeColor,
          style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
      }
    }
  }
}

@Composable
private fun ExternalLinkIcon(color: Color) {
  Canvas(modifier = Modifier.size(14.dp)) {
    val w = size.width
    val h = size.height
    val stroke = 1.4.dp.toPx()
    val boxPath = Path().apply {
      moveTo(w * 0.55f, h * 0.15f)
      lineTo(w * 0.15f, h * 0.15f)
      lineTo(w * 0.15f, h * 0.85f)
      lineTo(w * 0.85f, h * 0.85f)
      lineTo(w * 0.85f, h * 0.45f)
    }
    drawPath(boxPath, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
    drawLine(
      color = color,
      start = Offset(w * 0.45f, h * 0.55f),
      end = Offset(w * 0.85f, h * 0.15f),
      strokeWidth = stroke,
      cap = StrokeCap.Round
    )
    drawLine(
      color = color,
      start = Offset(w * 0.6f, h * 0.15f),
      end = Offset(w * 0.85f, h * 0.15f),
      strokeWidth = stroke,
      cap = StrokeCap.Round
    )
    drawLine(
      color = color,
      start = Offset(w * 0.85f, h * 0.15f),
      end = Offset(w * 0.85f, h * 0.4f),
      strokeWidth = stroke,
      cap = StrokeCap.Round
    )
  }
}
