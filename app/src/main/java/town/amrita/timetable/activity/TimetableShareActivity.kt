package town.amrita.timetable.activity

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.core.content.IntentCompat
import town.amrita.timetable.ui.RootScreen
import town.amrita.timetable.ui.Route
import town.amrita.timetable.ui.TimetableTheme

class TimetableShareActivity : ComponentActivity() {
  @OptIn(ExperimentalMaterial3Api::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
      ?: intent.data

    setContent {
      TimetableTheme {
        RootScreen(startRoute = Route.ShareScreenRoute(uri))
      }
    }
  }
}