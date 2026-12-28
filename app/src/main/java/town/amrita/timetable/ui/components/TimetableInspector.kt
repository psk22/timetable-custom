package town.amrita.timetable.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import town.amrita.timetable.utils.LoadedTimetable
import java.time.DayOfWeek

@Composable
fun TimetableInspector(
  modifier: Modifier = Modifier,
  loaded: LoadedTimetable,
  filename: String,
  day: DayOfWeek,
  dayChanged: (DayOfWeek) -> Unit,
  horizontalPadding: Dp = 24.dp
) {
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (loaded.warnings.isNotEmpty()) {
      Text(
        text = "⚠️ ${loaded.warnings.joinToString(" ")}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = horizontalPadding)
      )
    }

    TimetablePreview(
      modifier = Modifier
        .weight(1f)
        .fillMaxSize(),
      timetable = loaded.timetable,
      day = day,
      dayChanged = dayChanged,
      horizontalPadding = horizontalPadding
    )
  }
}
