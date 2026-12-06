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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.xiwei.app.ui.EntryScreen
import dev.xiwei.app.ui.EvidenceScreen
import dev.xiwei.app.ui.GlassBackdrop
import dev.xiwei.app.ui.HomeScreen
import dev.xiwei.app.ui.LocalGlass
import dev.xiwei.app.ui.PredictScreen
import dev.xiwei.app.ui.RecordScreen
import dev.xiwei.app.ui.RuleScreen
import dev.xiwei.app.ui.SettingsScreen
import dev.xiwei.app.ui.XiweiTheme
import dev.xiwei.app.ui.glass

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

    /** 别的 App 分享过来的文字直接进入口卡。 */
    private fun receive(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(vm::importText)
    }
}

@Composable
private fun App(vm: SessionViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    BackHandler(enabled = s.screen != Screen.HOME) { vm.go(Screen.HOME) }
    Box(Modifier.fillMaxSize()) {
        GlassBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (s.screen) {
                Screen.HOME -> HomeScreen(home, { vm.importText("") }, vm::openRules, vm::review, vm::open) { vm.go(Screen.SETTINGS) }
                Screen.ENTRY -> EntryScreen(s, vm::edit, vm::parse, vm::verify, vm::save, vm::tapPremise)
                Screen.PREDICT -> PredictScreen(s, vm::guess, vm::reason, vm::hint, vm::showReference, vm::submit, vm::skip)
                Screen.EVIDENCE -> EvidenceScreen(s) { vm.go(Screen.RECORD) }
                Screen.RECORD -> RecordScreen(s, home, vm::nextVariant, vm::openRules) { vm.go(Screen.HOME) }
                Screen.RULE -> RuleScreen(s, home, vm::editRule, vm::organize, vm::checkRule)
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
    Row(
        modifier
            .safeDrawingPadding()
            .padding(16.dp)
            .fillMaxWidth()
            .glass(LocalGlass.current, RoundedCornerShape(24.dp), elevation = 16.dp)
            .padding(start = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
        TextButton(onClick = onDismiss) { Text("知道了") }
    }
}

/** 引擎在算时盖一层磨砂，告诉学生它在干什么（SymPy 首次导入要几秒）。 */
@Composable
private fun Busy(label: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
            // 挡住下面的按钮，免得算到一半又点一次
            .pointerInput(Unit) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(40.dp).glass(LocalGlass.current, RoundedCornerShape(28.dp), elevation = 20.dp).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
