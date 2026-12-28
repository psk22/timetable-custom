package town.amrita.timetable.ui.picker

import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.validate
import town.amrita.timetable.ui.TimetableTheme
import town.amrita.timetable.ui.components.TimetableInspector
import town.amrita.timetable.ui.components.TimetableScaffold
import town.amrita.timetable.utils.LoadedTimetable
import town.amrita.timetable.utils.TODAY
import town.amrita.timetable.utils.getDisplayName
import town.amrita.timetable.utils.loadTimetableFromUri
import town.amrita.timetable.utils.saveLocalTimetable

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TimetableShareScreen(uri: Uri?, goToConfig: (Timetable, Uri) -> Unit = { _, _ -> }) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var name by remember { mutableStateOf("") }
  var loaded by remember { mutableStateOf<LoadedTimetable?>(null) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var isLoading by remember { mutableStateOf(false) }
  var selectedDay by remember(uri) { mutableStateOf(TODAY) }
  var selectedSectionIndex by remember(uri) { mutableStateOf(0) }

  val activeLoaded = remember(loaded, selectedSectionIndex) {
    loaded?.selectSection(selectedSectionIndex)
  }

  val validationResult =
    remember(activeLoaded) { activeLoaded?.timetable?.validate() ?: emptyList() }

  val loadUri: () -> Unit = {
    if (uri != null) {
      scope.launch {
        isLoading = true
        loadError = null
        try {
          name = context.getDisplayName(uri)
          loaded = withContext(Dispatchers.IO) { context.loadTimetableFromUri(uri) }
        } catch (e: Exception) {
          Log.e("Timetable", "Failed to import shared timetable", e)
          loadError = e.message ?: e::class.java.simpleName
        } finally {
          isLoading = false
        }
      }
    }
  }

  LaunchedEffect(uri) {
    loadUri()
  }

  TimetableTheme {
    TimetableScaffold("Import Timetable") { horizontalPadding ->
      Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (uri == null) {
          Text("No URI provided", Modifier.padding(horizontal = horizontalPadding))
          return@Column
        }

        if (isLoading) {
          Box(
            Modifier
              .weight(1f)
              .fillMaxSize(),
            contentAlignment = Alignment.Center
          ) {
            CircularWavyProgressIndicator()
          }
          return@Column
        }

        loadError?.let { error ->
          Column(
            Modifier
              .padding(horizontal = horizontalPadding)
              .weight(1f)
              .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text("⚠️ Error: $error")
            Button(onClick = loadUri) {
              Text("Retry")
            }
          }
          return@Column
        }

        activeLoaded?.let { currentLoaded ->
          Text(name, Modifier.padding(horizontal = horizontalPadding))
          if ((loaded?.sections?.size ?: 0) > 1) {
            LazyRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              contentPadding = PaddingValues(horizontal = horizontalPadding)
            ) {
              itemsIndexed(loaded!!.sections) { idx, section ->
                FilterChip(
                  selected = idx == selectedSectionIndex,
                  onClick = { selectedSectionIndex = idx },
                  label = { Text(section.label) }
                )
              }
            }
          }
          if (validationResult.isEmpty()) {
            TimetableInspector(
              Modifier
                .weight(1f)
                .fillMaxSize(),
              loaded = currentLoaded,
              filename = name,
              day = selectedDay,
              dayChanged = { selectedDay = it },
              horizontalPadding = horizontalPadding
            )
          } else {
            Column(
              Modifier
                .padding(horizontal = horizontalPadding)
                .weight(1f)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(text = "⚠️ Errors found", fontWeight = FontWeight.Medium)
              validationResult.forEach {
                Text(it)
              }
            }
          }

          val needsConfig = currentLoaded.timetable.config.isNotEmpty()

          Box(Modifier.padding(horizontal = horizontalPadding)) {
            if (needsConfig) {
              Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = validationResult.isEmpty(),
                onClick = {
                  goToConfig(currentLoaded.timetable, uri)
                }
              ) {
                Text("Continue")
              }
            } else {
              UseTimetableButton(
                modifier = Modifier.fillMaxWidth(),
                enabled = validationResult.isEmpty(),
                onApplyTimetable = {
                  context.saveLocalTimetable(name, currentLoaded.timetable, emptyMap())
                }
              )
            }
          }
        }
      }
    }
  }
}
