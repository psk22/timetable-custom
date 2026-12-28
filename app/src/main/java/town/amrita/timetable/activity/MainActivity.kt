package town.amrita.timetable.activity

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import town.amrita.timetable.models.widgetConfig
import town.amrita.timetable.ui.RootScreen
import town.amrita.timetable.ui.Route
import town.amrita.timetable.ui.TimetableTheme

val LocalWidgetId = staticCompositionLocalOf { AppWidgetManager.INVALID_APPWIDGET_ID }

class MainActivity : ComponentActivity() {
  var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    appWidgetId = intent?.extras?.getInt(
      AppWidgetManager.EXTRA_APPWIDGET_ID,
      AppWidgetManager.INVALID_APPWIDGET_ID
    ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

    val startRoute = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
      runBlocking { widgetConfig.data.first() }.file == null
    ) {
      Route.RegistryRoute
    } else {
      Route.HomeRoute
    }

    setContent {
      TimetableTheme {
        CompositionLocalProvider(LocalWidgetId provides appWidgetId) {
          RootScreen(startRoute = startRoute)
        }
      }
    }
  }

  override fun finish() {
    val currentFileKey = runBlocking { widgetConfig.data.first() }.file
    if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && currentFileKey != null) {
      val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
      setResult(RESULT_OK, resultValue)
    }
    super.finish()
  }
}