package town.amrita.timetable.ui.picker

import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import town.amrita.timetable.models.Timetable
import town.amrita.timetable.models.validate
import town.amrita.timetable.ui.components.TimetableInspector
import town.amrita.timetable.ui.components.TimetableScaffold
import town.amrita.timetable.utils.LoadedTimetable
import town.amrita.timetable.utils.TODAY
import town.amrita.timetable.utils.getDisplayName
import town.amrita.timetable.utils.loadTimetableFromUri
import town.amrita.timetable.utils.saveLocalTimetable

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LocalPickerScreen(
  viewModel: LocalPickerScreenViewModel = viewModel(),
  goToConfig: (Timetable, Uri) -> Unit = { _, _ -> }
) {
  val state = viewModel.state.collectAsStateWithLifecycle().value
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  val readFromUri = { uri: Uri ->
    scope.launch {
      val filename = context.getDisplayName(uri)
      viewModel.fileLoading(uri, filename)
      try {
        val loaded = withContext(Dispatchers.IO) { context.loadTimetableFromUri(uri) }
        viewModel.fileSelected(uri, filename, loaded)
      } catch (e: Exception) {
        Log.e("Timetable", "Failed to read local file: $filename", e)
        viewModel.fileReadError(uri, filename, e.message ?: e::class.java.simpleName)
      }
    }
  }

  val launcher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      Log.d("Timetable", uri?.toString() ?: "no uri")
      uri?.let(readFromUri)
    }

  TimetableScaffold(title = "Select File") { horizontalPadding ->

    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Row(
        Modifier.padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        FilledTonalButton(onClick = {
          launcher.launch(arrayOf("application/json", "application/pdf"))
        }) {
          Text("Pick PDF / JSON")
        }

        (state as? LocalPickerScreenState.Selected)?.filename?.let {
          Text(it, style = MaterialTheme.typography.bodyMedium)
        }
      }

      when (state) {
        LocalPickerScreenState.NotSelected ->
          Spacer(
            Modifier
              .weight(1f)
              .fillMaxSize()
          )

        is LocalPickerScreenState.Selected ->
          with(state.timetable) {
            var selectedDay by remember(state.uri) { mutableStateOf(TODAY) }

            when (this) {
              LocalTimetableState.Loading ->
                Box(
                  Modifier
                    .weight(1f)
                    .fillMaxSize(),
                  contentAlignment = Alignment.Center
                ) {
                  Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                  ) {
                    CircularWavyProgressIndicator()
                    Text(
                      "Converting & inspecting timetable...",
                      style = MaterialTheme.typography.bodyMedium
                    )
                  }
                }

              is LocalTimetableState.ReadError ->
                Column(
                  Modifier
                    .padding(horizontal = horizontalPadding)
                    .weight(1f)
                    .fillMaxSize(),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  Text("⚠️ Error: $message")
                  Button(
                    onClick = { readFromUri(state.uri) }
                  ) {
                    Text("Retry")
                  }
                }

              is LocalTimetableState.ValidationError ->
                Column(
                  Modifier
                    .padding(horizontal = horizontalPadding)
                    .weight(1f)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                  verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  Text(text = "⚠️ Errors found", fontWeight = FontWeight.Medium)
                  errors.forEach {
                    Text(it)
                  }
                }

              is LocalTimetableState.Selected -> {
                val activeLoaded = remember(loaded, state.selectedSectionIndex) {
                  loaded.selectSection(state.selectedSectionIndex)
                }
                Column(
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  if (loaded.sections.size > 1) {
                    LazyRow(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = horizontalPadding
                      )
                    ) {
                      itemsIndexed(loaded.sections) { idx, section ->
                        FilterChip(
                          selected = idx == state.selectedSectionIndex,
                          onClick = { viewModel.selectSection(idx) },
                          label = { Text(section.label) }
                        )
                      }
                    }
                  }
                  TimetableInspector(
                    Modifier
                      .weight(1f)
                      .fillMaxSize(),
                    loaded = activeLoaded,
                    filename = state.filename,
                    day = selectedDay,
                    dayChanged = { newDay -> selectedDay = newDay },
                    horizontalPadding = horizontalPadding
                  )
                }
              }
            }
          }
      }

      val selectedState = state as? LocalPickerScreenState.Selected
      val selectedTimetableState = selectedState?.timetable as? LocalTimetableState.Selected
      val selectedLoaded = selectedTimetableState?.let {
        it.loaded.selectSection(selectedState.selectedSectionIndex)
      }
      val selectedTimetable = selectedLoaded?.timetable
      val needsConfig = selectedTimetable?.config?.isNotEmpty() == true

      Box(Modifier.padding(horizontal = horizontalPadding)) {
        if (needsConfig) {
          Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = true,
            onClick = {
              val uri = selectedState.uri
              goToConfig(selectedTimetable, uri)
            }
          ) {
            Text("Continue")
          }
        } else {
          UseTimetableButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = selectedTimetable != null,
            onApplyTimetable = {
              if (selectedState != null && selectedTimetable != null) {
                context.saveLocalTimetable(
                  selectedState.filename,
                  selectedTimetable,
                  emptyMap()
                )
              }
            }
          )
        }
      }
    }
  }
}

sealed class LocalPickerScreenState {
  object NotSelected : LocalPickerScreenState()
  data class Selected(
    val uri: Uri,
    val filename: String,
    val timetable: LocalTimetableState,
    val selectedSectionIndex: Int = 0
  ) : LocalPickerScreenState()
}

sealed class LocalTimetableState {
  object Loading : LocalTimetableState()
  data class ReadError(val message: String) : LocalTimetableState()
  data class ValidationError(val errors: List<String>) : LocalTimetableState()
  data class Selected(val loaded: LoadedTimetable) : LocalTimetableState()
}

class LocalPickerScreenViewModel : ViewModel() {
  private val _state =
    MutableStateFlow<LocalPickerScreenState>(LocalPickerScreenState.NotSelected)
  val state = _state.asStateFlow()

  fun fileLoading(uri: Uri, filename: String) {
    _state.value =
      LocalPickerScreenState.Selected(uri, filename, LocalTimetableState.Loading)
  }

  fun fileSelected(uri: Uri, filename: String, loaded: LoadedTimetable) {
    val errors = loaded.timetable.validate()
    _state.value =
      LocalPickerScreenState.Selected(
        uri, filename,
        if (errors.isEmpty())
          LocalTimetableState.Selected(loaded)
        else
          LocalTimetableState.ValidationError(errors),
        selectedSectionIndex = 0
      )
  }

  fun selectSection(index: Int) {
    val current = _state.value as? LocalPickerScreenState.Selected ?: return
    _state.value = current.copy(selectedSectionIndex = index)
  }

  fun fileReadError(uri: Uri, filename: String, message: String) {
    _state.value =
      LocalPickerScreenState.Selected(uri, filename, LocalTimetableState.ReadError(message))
  }
}
