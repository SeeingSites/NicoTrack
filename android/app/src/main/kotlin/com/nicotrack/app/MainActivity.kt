@file:OptIn(ExperimentalMaterial3Api::class)

package com.nicotrack.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nicotrack.core.LogEntry
import java.io.File
import kotlinx.coroutines.delay

val Teal = Color(0xFF0F766E)
val TealLight = Color(0xFF2DD4BF)
val Amber = Color(0xFFB45309)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // UI tests pass these extras to work on throwaway data.
        if (intent.getBooleanExtra(EXTRA_UI_TEST, false)) {
            val file = File(cacheDir, "nicotrack-uitest-${System.nanoTime()}.json")
            Store.init(this, testFile = file)
            if (intent.getBooleanExtra(EXTRA_SEED, false)) Store.replaceAll(Store.sampleData())
        } else {
            Store.init(this)
        }
        AlertScheduler.ensureChannel(this)
        setContent { NicoTrackTheme { NicoTrackApp() } }
    }

    companion object {
        const val EXTRA_UI_TEST = "uitest"
        const val EXTRA_SEED = "seed"
    }
}

@Composable
fun NicoTrackTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = TealLight, secondary = TealLight, tertiary = Color(0xFFFBBF24))
    } else {
        lightColorScheme(
            primary = Teal,
            onPrimary = Color.White,
            secondary = Teal,
            tertiary = Amber,
            background = Color(0xFFF3F0E8),
            onBackground = Color(0xFF1C1917),
            surface = Color(0xFFFFFCF7),
            onSurface = Color(0xFF1C1917),
            surfaceVariant = Color(0xFFF6F1E8),
            onSurfaceVariant = Color(0xFF78716C),
            outline = Color(0xFFE4DDD0),
            outlineVariant = Color(0xFFE4DDD0),
            surfaceContainerLowest = Color(0xFFFFFCF7),
            surfaceContainerLow = Color(0xFFF8F4EC),
            surfaceContainer = Color(0xFFF3F0E8),
            surfaceContainerHigh = Color(0xFFEDE8DC),
            surfaceContainerHighest = Color(0xFFFFFCF7),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/** Screens shown on top of the tabs. */
sealed interface Overlay {
    data object QuickLog : Overlay
    data class Entry(val existing: LogEntry?) : Overlay
    data object Products : Overlay
}

@Composable
fun NicoTrackApp() {
    val data by Store.data.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }

    // Levels change with time even when nothing is logged.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            tick++
        }
    }
    val now = remember(data, tick) { System.currentTimeMillis() }

    val current = overlay
    if (current != null) {
        BackHandler { overlay = null }
        when (current) {
            Overlay.QuickLog -> QuickLogScreen(data, onClose = { overlay = null })
            is Overlay.Entry -> EntryScreen(data, current.existing, onClose = { overlay = null })
            Overlay.Products -> ProductsScreen(data, onClose = { overlay = null })
        }
        return
    }

    val tabs = listOf(
        Triple("Today", Icons.Filled.Home, "tabToday"),
        Triple("History", Icons.AutoMirrored.Filled.List, "tabHistory"),
        Triple("Stats", Icons.Filled.Info, "tabStats"),
        Triple("Settings", Icons.Filled.Settings, "tabSettings"),
    )
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (tab == 0) "NicoTrack" else tabs[tab].first) }) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, (title, icon, tag) ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(title) },
                        modifier = Modifier.testTag(tag),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> TodayScreen(data, now, onOverlay = { overlay = it })
                1 -> HistoryScreen(data, onEdit = { overlay = Overlay.Entry(it) })
                2 -> StatsScreen(data, now)
                else -> SettingsScreen(data, onProducts = { overlay = Overlay.Products })
            }
        }
    }
}

/** A full-screen page with a back arrow, used for the overlays. */
@Composable
fun OverlayScaffold(
    title: String,
    onClose: () -> Unit,
    actions: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { actions() },
            )
        },
    ) { padding -> content(Modifier.padding(padding)) }
}

/** A decimal number input that reports null when empty or not a number. */
@Composable
fun NumberField(
    label: String,
    value: Double?,
    onChange: (Double?) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    var text by remember { mutableStateOf(value?.let(Fmt::plain) ?: "") }
    // Follow changes made elsewhere, without fighting what is being typed.
    LaunchedEffect(value) {
        val typed = text.replace(',', '.').toDoubleOrNull()
        if (typed != value && (typed == null || value == null || kotlin.math.abs(typed - value) > 0.005)) {
            text = value?.let(Fmt::plain) ?: ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onChange(it.replace(',', '.').toDoubleOrNull())
        },
        label = { Text(label) },
        supportingText = supporting?.let { hint -> { Text(hint) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}
