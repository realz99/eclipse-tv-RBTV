package com.nuvio.tv.live

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.livetv.ui.*
import kotlinx.coroutines.*

internal val ice = Color(0xff84d3ff)
internal val ink = Color(0xff041224)

@Composable
internal fun LiveScreen(settings: () -> Unit) {
    val tv = LocalLive.current
    if (!tv.enabled) return
    key(tv) {
        val context = LocalContext.current.applicationContext
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val scope = rememberCoroutineScope()
        val vm = remember { LiveTvViewModel(context,tv,scope) }
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while(isActive) {
                    tv.ensure(true)
                    delay(MINUTE)
                }
            }
        }
        DisposableEffect(vm) {
            onDispose { tv.fullscreen=false; vm.playback.close() }
        }
        var showGames by remember { mutableStateOf(false) }
        if (tv.fullscreen) {
            BackHandler { tv.fullscreen=false }
            LiveTvPlayerScreen(onBack={ tv.fullscreen=false },viewModel=vm)
        } else if (showGames) {
            BackHandler { showGames=false }
            Box(Modifier.fillMaxSize().padding(top=55.dp)) {
                LiveGamesScreen(
                    onBack = { showGames=false },
                    onPlay = { channel ->
                        vm.playback.play(channel)
                        tv.fullscreen = true
                    }
                )
            }
        } else {
            Box(Modifier.fillMaxSize().background(ocean).padding(top=55.dp)) {
                LiveTvGuideScreen(onOpenFullscreen={tv.fullscreen=true},
                    onOpenSettings={tv.openSetup=true;settings()},
                    onOpenGames={ showGames=true },
                    viewModel=vm)
            }
        }
    }
}
