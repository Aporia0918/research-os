package dev.xiwei.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.xiwei.app.ui.CheckSheet
import dev.xiwei.app.ui.DataScreen
import dev.xiwei.app.ui.EditScreen
import dev.xiwei.app.ui.Hairline
import dev.xiwei.app.ui.HomeScreen
import dev.xiwei.app.ui.InputScreen
import dev.xiwei.app.ui.PremiseScreen
import dev.xiwei.app.ui.PrimaryButton
import dev.xiwei.app.ui.ProgressThread
import dev.xiwei.app.ui.RuleScreen
import dev.xiwei.app.ui.SettingsScreen
import dev.xiwei.app.ui.SheetHandle
import dev.xiwei.app.ui.TextAction
import dev.xiwei.app.ui.VariantScreen
import dev.xiwei.app.ui.XiweiTheme
import dev.xiwei.app.ui.Xw
import dev.xiwei.app.ui.XwType
import dev.xiwei.app.ui.ZeroScreen
import dev.xiwei.app.ui.damped
import java.io.File

class MainActivity : ComponentActivity() {
    val vm: SessionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 底栏透明：抽屉、底部动作条的底色一直铺到屏幕下沿；深色模式跟系统走（切换时 Activity 会重建）
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(navigationBarStyle = if (night) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) receive(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent { XiweiTheme { App(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** 别的 App 分享过来的文字直接读题、在抽屉里核对；分享来的截图按拍照读题走。 */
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
            intent.type?.startsWith("image/") == true && image != null -> vm.importPhoto({ Photo.load(this, image) })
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
    val album =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { vm.importPhoto({ Photo.load(context, it) }) }
        }
    val shot = remember { photoUri(context) }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            if (taken) vm.importPhoto({ Photo.load(context, shot) })
        }
    // 引擎在算时返回键先吞掉：免得退回工作台以后，算完的结果又把页面拽回去
    BackHandler(enabled = s.screen != Screen.HOME || s.busy != null) { if (s.busy == null) vm.back() }
    // 每个页面各自从顶上开始；核对弹层盖在工作台上，和工作台共用一个位置
    val scroll = remember(if (s.screen == Screen.CHECK) Screen.HOME else s.screen) { ScrollState(0) }
    // 底部要么是提示条，要么是工作台的「新建核验」，正文末尾给它留出位置
    val dock = s.screen == Screen.HOME || s.screen == Screen.CHECK
    val bar = s.notice != null || (s.removed != null && s.screen == Screen.DATA)
    Box(Modifier.fillMaxSize().background(Xw.colors.background)) {
        // 横屏和平板上正文不铺满：一栏最宽 600dp 居中，零世界放宽到两栏。
        // 正文至少一屏高：内容短的页面，主按钮由 Push() 推到页底，不悬在半屏
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val screen = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier
                        .widthIn(max = if (s.screen == Screen.ZERO) 1000.dp else 600.dp)
                        .fillMaxWidth()
                        .heightIn(min = screen)
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (dock || bar) 88.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Pages(s, home, vm, album = {
                        album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, camera = { camera.launch(shot) }, csv = { pickCsv.launch(arrayOf("text/*", "application/csv")) })
                }
            }
        }
        if (s.screen == Screen.CHECK) {
            PaperSheet(vm::back, bottom = if (bar || s.busy != null) 88.dp else 16.dp) {
                CheckSheet(s, vm::edit, vm::resolve, vm::parse, vm::confirm, vm::save)
            }
        }
        // 引擎在算时挡住下面的按钮，免得算到一半又点一次
        if (s.busy != null) Box(Modifier.fillMaxSize().pointerInput(Unit) {})
        Column(Modifier.align(Alignment.BottomCenter)) {
            when {
                s.busy != null -> Busy(s.busy!!)
                s.notice != null -> Bar(s.notice!!, "知道了", vm::dismissNotice)
                s.removed != null && s.screen == Screen.DATA -> Bar("已删除一道题", "撤销", vm::undoRemove)
                s.screen == Screen.HOME -> Dock("新建核验", vm::compose)
            }
        }
    }
}

/** 按当前页面画正文。页面都排在一根纵向的 Column 里，能用 Push() 把动作推到页底。 */
@Composable
private fun ColumnScope.Pages(
    s: UiState,
    home: Home,
    vm: SessionViewModel,
    album: () -> Unit,
    camera: () -> Unit,
    csv: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val home0 = vm::back
    when (s.screen) {
        Screen.HOME, Screen.CHECK ->
            HomeScreen(home, vm::open, vm::openRules, { vm.go(Screen.ZERO) }, { vm.go(Screen.DATA) }) {
                vm.go(Screen.SETTINGS)
            }
        Screen.INPUT ->
            InputScreen(
                s,
                home0,
                vm::edit,
                vm::parse,
                album,
                camera,
            )
        Screen.PREMISE -> PremiseScreen(s, home0, vm::pick, vm::verify, home0, vm::openEdits)
        Screen.VARIANT ->
            VariantScreen(
                s,
                home,
                home0,
                vm::guess,
                vm::reason,
                vm::hint,
                vm::showReference,
                vm::submit,
                vm::skip,
                vm::nextVariant,
                vm::openRules,
                home0,
                vm::openEdits,
            )
        Screen.EDIT -> EditScreen(s, vm::back, vm::clearWhatIf, vm::whatIf)
        Screen.RULE -> RuleScreen(s, home, home0, vm::editRule, vm::organize, vm::checkRule)
        Screen.ZERO ->
            ZeroScreen(
                s,
                home0,
                vm::editZero,
                csv,
                vm::runZero,
                { shareSvg(context, it) },
            ) {
                clipboard.setText(AnnotatedString(it))
                vm.notify("报告摘要已复制")
            }
        Screen.SETTINGS -> SettingsScreen(vm.settings, home0, vm::saveSettings)
        Screen.DATA -> DataScreen(home, s.removed, home0, vm::remove, vm::undoRemove, vm::forgetRemoved)
    }
}

/** 纸张底部抽屉：PaperElevated 底，上沿 16dp 圆角，阻尼滑入；高度随内容，最多九成屏，底下有提示条时让出位置；点上面的蒙层收起。 */
@Composable
private fun BoxScope.PaperSheet(
    onDismiss: () -> Unit,
    bottom: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val quiet = remember { MutableInteractionSource() }
    val tall = LocalConfiguration.current.screenHeightDp.dp * 0.9f
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    Box(Modifier.fillMaxSize().background(Xw.colors.ink.copy(alpha = 0.16f)).clickable(quiet, null, onClick = onDismiss))
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(damped()) { it }) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .heightIn(max = tall)
                .background(Xw.colors.elevated, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .clickable(quiet, null) {}
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetHandle()
            content()
        }
    }
}

/** 底部提示条：浮在纸面上的一条，上沿一根发丝线，不加投影。 */
@Composable
private fun Bar(
    text: String,
    action: String,
    onAction: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Xw.colors.elevated)) {
        Hairline()
        Row(
            Modifier.navigationBarsPadding().padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = XwType.small, color = Xw.colors.ink, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
            TextAction(action, onAction, color = Xw.colors.ink, style = XwType.small)
        }
    }
}

/** 工作台底部的动作条：发丝线上沿，一个主按钮，滚动时一直在拇指下面。 */
@Composable
private fun Dock(
    text: String,
    onClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Xw.colors.background)) {
        Hairline()
        Box(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            PrimaryButton(text, onClick, Modifier.widthIn(max = 560.dp))
        }
    }
}

/** 引擎在算：底部一根进度细线加一句它在做什么（SymPy 首次导入要几秒）。 */
@Composable
private fun Busy(label: String) {
    Column(Modifier.fillMaxWidth().background(Xw.colors.elevated)) {
        ProgressThread(true)
        Text(
            label,
            style = XwType.small,
            color = Xw.colors.inkSecondary,
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
        )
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

/** 矢量徽章存成 SVG，经 FileProvider 交给系统分享（贴进报告、论文附录）。 */
private fun shareSvg(
    context: Context,
    svg: String,
) {
    val file = File(context.cacheDir, "badges").apply { mkdirs() }.resolve("零世界审计徽章.svg")
    file.writeText(svg)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("image/svg+xml")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "导出矢量徽章"))
}
