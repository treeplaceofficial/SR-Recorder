package com.recora.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.recora.app.App
import com.recora.app.R
import com.recora.app.core.Crash
import com.recora.app.media.Item
import com.recora.app.rec.BubbleService
import com.recora.app.rec.Rec
import com.recora.app.ui.home.HomeScreen
import com.recora.app.ui.library.LibraryScreen
import com.recora.app.ui.player.Viewer
import com.recora.app.ui.settings.SettingsScreen
import com.recora.app.ui.theme.RecoraTheme
import com.recora.app.ui.theme.isDark
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN = "com.recora.app.OPEN"
        const val EXTRA_VIDEO = "video"
    }

    /** A file to open, from a notification. */
    private val opening = mutableStateOf<Item?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent {
            val p = prefs()
            val dark = isDark(p)
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                )
            }
            RecoraTheme(p) { Root(opening.value) { opening.value = null } }
        }
        Crash.offer(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Lib.refresh(this@MainActivity)
                // A new recording or screenshot appears in the library at once.
                Rec.state.map { it.lastSaved to it.lastShot }.distinctUntilChanged().collect { Lib.refresh(this@MainActivity) }
            }
        }
        lifecycleScope.launch {
            val p = App.app.settings.now()
            if (p.quickBubble) BubbleService.start(this@MainActivity)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        if (i?.action != ACTION_OPEN) return
        val uri: Uri = i.data ?: return
        val video = i.getBooleanExtra(EXTRA_VIDEO, true)
        val where = when {
            uri.scheme == "file" -> Item.Where.FILE
            android.provider.DocumentsContract.isDocumentUri(this, uri) -> Item.Where.TREE
            else -> Item.Where.STORE
        }
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment ?: ""
        opening.value = Item(uri, name, video, 0, System.currentTimeMillis(), 0, 0, 0, where)
    }
}

@Composable
private fun Root(fromOutside: Item?, consumed: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var open by androidx.compose.runtime.remember { mutableStateOf<Item?>(null) }
    LaunchedEffect(fromOutside) { if (fromOutside != null) { open = fromOutside; consumed() } }
    BackHandler(open == null && tab != 0) { tab = 0 }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    val items = listOf(
                        Triple(R.string.tab_home, Icons.Rounded.Home, Icons.Outlined.Home),
                        Triple(R.string.tab_library, Icons.Rounded.VideoLibrary, Icons.Outlined.VideoLibrary),
                        Triple(R.string.tab_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
                    )
                    items.forEachIndexed { i, (label, on, off) ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Icon(if (tab == i) on else off, null) },
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
            },
        ) { pad ->
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(220, delayMillis = 40)) + slideInHorizontally(tween(260)) { it / 12 * dir }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally(tween(260)) { -it / 12 * dir })
                },
                label = "tabs",
                modifier = Modifier.padding(pad),
            ) { t ->
                when (t) {
                    0 -> HomeScreen(onOpen = { open = it }, onAll = { tab = 1 }, onSettings = { tab = 2 })
                    1 -> LibraryScreen(onOpen = { open = it })
                    else -> SettingsScreen()
                }
            }
        }
        AnimatedContent(
            targetState = open,
            transitionSpec = { (fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 0.96f)) togetherWith (fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 0.98f)) },
            label = "viewer",
        ) { item ->
            if (item != null) Viewer(item, onClose = { open = null })
        }
    }
}
