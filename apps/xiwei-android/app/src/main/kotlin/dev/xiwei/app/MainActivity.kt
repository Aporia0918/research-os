package dev.xiwei.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.xiwei.app.ui.DefuseScreen
import dev.xiwei.app.ui.HomeScreen
import dev.xiwei.app.ui.ImportScreen
import dev.xiwei.app.ui.Prism
import dev.xiwei.app.ui.ResultScreen
import dev.xiwei.app.ui.SettingsScreen
import dev.xiwei.app.ui.WallScreen
import dev.xiwei.app.ui.XiweiTheme

class MainActivity : ComponentActivity() {
    private val vm: SessionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent { XiweiTheme { App(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** 别的 App 分享过来的文字直接进读题页。 */
    private fun receive(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(vm::importText)
    }
}

@Composable
private fun App(vm: SessionViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    BackHandler(enabled = s.screen != Screen.HOME) { vm.go(Screen.HOME) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (s.screen) {
                Screen.HOME -> HomeScreen(home, { vm.importText("") }, vm::review, vm::open) { vm.go(Screen.SETTINGS) }
                Screen.IMPORT -> ImportScreen(s, vm::edit, vm::parse)
                Screen.WALL -> WallScreen(s, vm::tapWall, vm::letEngineChoose)
                Screen.DEFUSE -> DefuseScreen(s, vm::hint, vm::submit)
                Screen.RESULT -> ResultScreen(s, vm::nextVariant) { vm.go(Screen.HOME) }
                Screen.SETTINGS -> SettingsScreen(vm.settings, vm::saveSettings)
            }
        }
        s.notice?.let { Notice(it, vm::dismissNotice, Modifier.align(Alignment.BottomCenter)) }
        s.busy?.let { Busy(it) }
    }
}

@Composable
private fun Notice(
    text: String,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.safeDrawingPadding().padding(16.dp).fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("知道了", color = Prism.Amber) }
        }
    }
}

/** 引擎在算时盖一层，告诉学生它在干什么（SymPy 首次导入要几秒）。 */
@Composable
private fun Busy(label: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f))
            // 挡住下面的按钮，免得算到一半又点一次
            .pointerInput(Unit) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = Prism.Amber, modifier = Modifier.size(40.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
