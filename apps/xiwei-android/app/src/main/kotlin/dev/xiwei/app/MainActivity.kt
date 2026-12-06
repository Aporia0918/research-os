package dev.xiwei.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.xiwei.app.engine.NullAudit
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
import dev.xiwei.app.ui.ZeroScreen
import dev.xiwei.app.ui.badgeBitmap
import dev.xiwei.app.ui.glass
import java.io.File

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

    /** 别的 App 分享过来的文字直接进入口卡；分享来的截图先在手机上识别文字。 */
    private fun receive(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val image =
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        when {
            intent.type?.startsWith("image/") == true && image != null -> vm.importPhoto { Photo.read(this, image) }
            else -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let(vm::importText)
        }
    }
}

@Composable
private fun App(vm: SessionViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pickCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { readCsv(context, it)?.let { (name, text) -> vm.loadCsv(name, text) } ?: vm.notify("这个文件读不了（超过 2 MB 或不是文本）") }
        }
    val share: (NullAudit) -> Unit = { shareBadge(context, it) }
    val album =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { vm.importPhoto { Photo.read(context, it) } }
        }
    val shot = remember { photoUri(context) }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            if (taken) vm.importPhoto { Photo.read(context, shot) }
        }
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
                Screen.HOME ->
                    HomeScreen(home, { vm.importText("") }, vm::openRules, vm::review, { vm.open(it) }, { vm.go(Screen.ZERO) }) {
                        vm.go(Screen.SETTINGS)
                    }
                Screen.ENTRY ->
                    EntryScreen(
                        s,
                        vm::edit,
                        vm::parse,
                        vm::verify,
                        vm::save,
                        vm::tapPremise,
                        { album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) { camera.launch(shot) }
                Screen.PREDICT -> PredictScreen(s, vm::guess, vm::reason, vm::hint, vm::showReference, vm::submit, vm::skip)
                Screen.EVIDENCE -> EvidenceScreen(s) { vm.go(Screen.RECORD) }
                Screen.RECORD -> RecordScreen(s, home, vm::nextVariant, vm::openRules) { vm.go(Screen.HOME) }
                Screen.RULE -> RuleScreen(s, home, vm::editRule, vm::organize, vm::checkRule)
                Screen.ZERO -> ZeroScreen(s, vm::editZero, { pickCsv.launch(arrayOf("text/*", "application/csv")) }, vm::runZero, share)
                Screen.SETTINGS -> SettingsScreen(vm.settings, vm::saveSettings)
            }
        }
        s.notice?.let { Notice(it, vm::dismissNotice, Modifier.align(Alignment.BottomCenter)) }
        s.busy?.let { Busy(it) }
    }
}

/** 导入的 CSV：取文件名和文本，太大就不读（零世界在手机上跑，数据要小）。 */
private fun readCsv(
    context: Context,
    uri: Uri,
): Pair<String, String>? {
    val name =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "数据.csv"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    return if (bytes.size > 2_000_000) null else name to bytes.decodeToString()
}

/** 相机把照片写进缓存目录里这个固定文件，经 FileProvider 给相机写入权限；识别完就没用了，下次覆盖。 */
private fun photoUri(context: Context): Uri {
    val file = File(context.cacheDir, "photos").apply { mkdirs() }.resolve("题目.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/** 徽章画成 PNG，经 FileProvider 交给系统分享（贴进报告、发给同学）。 */
private fun shareBadge(
    context: Context,
    audit: NullAudit,
) {
    val file = File(context.cacheDir, "badges").apply { mkdirs() }.resolve("零世界审计徽章.png")
    file.outputStream().use { badgeBitmap(audit).compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "分享审计徽章"))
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
