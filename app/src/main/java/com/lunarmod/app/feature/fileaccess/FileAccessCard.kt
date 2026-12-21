package com.lunarmod.app.feature.fileaccess

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lunarmod.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

@Composable
internal fun FileAccessCard() {
    val app = LocalContext.current.applicationContext
    val manager = remember(app) { FileAccessManager(app) }
    val scope = rememberCoroutineScope()
    var backend by rememberSaveable { mutableStateOf(manager.preferredBackend) }
    var hasSafTarget by remember { mutableStateOf(manager.hasSafTarget) }
    var shizukuDirectory by remember { mutableStateOf(manager.shizukuDirectory) }
    var shizuku by remember { mutableStateOf(shizukuStatus()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var checksum by remember { mutableStateOf<String?>(null) }
    var showMore by rememberSaveable { mutableStateOf(false) }
    var debugSettings by remember { mutableStateOf(debugSettings(app)) }
    val shizukuInstalled = runCatching { app.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0) }.isSuccess

    fun runAction(success: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        checksum = null
        scope.launch {
            try {
                action()
                failed = false
                status = success
            } catch (_: TimeoutCancellationException) {
                failed = true
                status = "Shizuku không phản hồi. Hãy kiểm tra kết nối và thử lại."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failed = true
                status = fixtureErrorMessage(failure)
            } finally {
                hasSafTarget = manager.hasSafTarget
                shizukuDirectory = manager.shizukuDirectory
                shizuku = shizukuStatus()
                busy = false
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runAction("Đã tạo tệp thử trong thư mục đã chọn.") {
            manager.selectSafDirectory(uri)
            hasSafTarget = manager.hasSafTarget
        }
    }

    DisposableEffect(Unit) {
        val connected = Shizuku.OnBinderReceivedListener { shizuku = shizukuStatus() }
        val disconnected = Shizuku.OnBinderDeadListener { shizuku = ShizukuStatus.OFFLINE }
        val permission = Shizuku.OnRequestPermissionResultListener { code, _ ->
            if (code == FIXTURE_PERMISSION_REQUEST) shizuku = shizukuStatus()
        }
        Shizuku.addBinderReceivedListenerSticky(connected)
        Shizuku.addBinderDeadListener(disconnected)
        Shizuku.addRequestPermissionResultListener(permission)
        onDispose {
            Shizuku.removeBinderReceivedListener(connected)
            Shizuku.removeBinderDeadListener(disconnected)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        shizuku = shizukuStatus()
        hasSafTarget = manager.hasSafTarget
        debugSettings = debugSettings(app)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phương thức truy cập tệp", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FileBackend.entries.forEach { option ->
                    FilterChip(
                        selected = backend == option,
                        onClick = {
                            backend = option
                            manager.preferredBackend = option
                            status = null
                            checksum = null
                        },
                        enabled = !busy,
                        label = { Text(when (option) {
                            FileBackend.SAF -> "SAF"
                            FileBackend.SHIZUKU -> "Shizuku"
                            FileBackend.ADB -> "ADB"
                            FileBackend.ROOT -> "Root"
                        }) },
                    )
                }
            }
            val ready = when (backend) {
                FileBackend.SAF -> hasSafTarget
                FileBackend.SHIZUKU, FileBackend.ROOT -> {
                    val required = if (backend == FileBackend.ROOT) ShizukuStatus.ROOT else ShizukuStatus.SHELL
                    if (backend == FileBackend.ROOT) {
                        Text("Chỉ dùng trên thiết bị thử nghiệm đã được cho phép. Hãy khởi động Shizuku bằng root từ ứng dụng Shizuku.", style = MaterialTheme.typography.bodySmall)
                        Text("Dịch vụ đọc và ghi tệp mẫu qua descriptor do SAF cấp.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("UserService mở trực tiếp tệp mẫu trong Download bằng UID shell. Không cần chọn thư mục qua SAF.", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(when (shizuku) {
                        ShizukuStatus.OFFLINE -> if (shizukuInstalled) "Shizuku chưa chạy." else "Chưa cài Shizuku."
                        ShizukuStatus.UNSUPPORTED -> "Cần Shizuku 13 trở lên với chế độ tương thích."
                        ShizukuStatus.NEEDS_PERMISSION -> "LunarMod chưa được cấp quyền Shizuku."
                        ShizukuStatus.DENIED -> "Quyền đã bị từ chối. Bạn có thể đổi quyền trong Shizuku."
                        ShizukuStatus.SHELL -> if (required == ShizukuStatus.SHELL) "Đã kết nối Shizuku bằng ADB."
                            else "Shizuku đang chạy bằng ADB. Root chưa sẵn sàng."
                        ShizukuStatus.ROOT -> if (required == ShizukuStatus.ROOT) "Đã kết nối Shizuku bằng root."
                            else "Shizuku đang chạy bằng root. Hãy chọn Root nếu thiết bị được phép thử nghiệm."
                    }, style = MaterialTheme.typography.bodySmall)
                    if (shizuku == ShizukuStatus.NEEDS_PERMISSION) {
                        OutlinedButton(enabled = !busy, onClick = {
                            runCatching { Shizuku.requestPermission(FIXTURE_PERMISSION_REQUEST) }.onFailure {
                                failed = true
                                status = "Không gửi được yêu cầu cấp quyền Shizuku."
                            }
                        }) { Text("Cấp quyền Shizuku") }
                    }
                    shizuku == required && if (backend == FileBackend.ROOT) hasSafTarget else shizukuDirectory != null
                }
                FileBackend.ADB -> {
                    Text(debugSettings, style = MaterialTheme.typography.bodySmall)
                    Text(if (BuildConfig.DEBUG) "Bản debug nhận lệnh thử tệp mẫu từ ADB trên máy tính. LunarMod không kiểm tra được phiên ADB của máy tính."
                        else "Chế độ thử qua ADB có trong bản debug.", style = MaterialTheme.typography.bodySmall)
                    if (BuildConfig.DEBUG) {
                        OutlinedButton(enabled = !busy, onClick = {
                            runCatching {
                                app.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure {
                                failed = true
                                status = "Không mở được Tùy chọn nhà phát triển."
                            }
                        }) { Text("Mở Tùy chọn nhà phát triển") }
                    }
                    false
                }
            }
            if (backend == FileBackend.SHIZUKU) {
                shizukuDirectory?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(enabled = !busy && shizuku == ShizukuStatus.SHELL, onClick = {
                    runAction("UserService đã tạo và đọc lại tệp mẫu trong Download.") { manager.prepareShizukuFixture() }
                }) { Text(if (shizukuDirectory == null) "Tạo tệp thử Shizuku" else "Tạo tệp thử Shizuku mới") }
            } else if (backend != FileBackend.ADB || BuildConfig.DEBUG) {
                Text(if (hasSafTarget) "Đã lưu quyền đọc và ghi SAF."
                    else "Chọn thư mục chia sẻ để LunarMod tạo một tệp mẫu.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !busy, onClick = { folderPicker.launch(null) }) {
                    Text(if (hasSafTarget) "Chọn thư mục khác" else "Chọn thư mục")
                }
            }
            if (backend != FileBackend.ADB) {
                val actions = if (showMore) FixtureAction.entries else basicActions
                actions.forEach { operation ->
                    FilledTonalButton(
                        onClick = { runAction(operation.completionMessage()) {
                            val result = manager.run(backend, operation)
                            val resultText = result.details ?: result.after?.let { after ->
                                val before = result.before?.let { "${it.take(12)} → " }.orEmpty()
                                "SHA-256 $before${after.take(12)}"
                            }
                            checksum = listOfNotNull(resultText, result.executorUid?.let { "Dịch vụ thực thi với UID $it" })
                                .joinToString("\n").ifEmpty { null }
                        } },
                        enabled = ready && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(operation.label()) }
                }
                TextButton(enabled = !busy, onClick = { showMore = !showMore }) {
                    Text(if (showMore) "Ẩn thao tác khác" else "Thao tác tệp khác")
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            checksum?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            status?.let {
                Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

private fun fixtureErrorMessage(failure: Exception): String =
    listOfNotNull(failure.localizedMessage, failure.cause?.localizedMessage).distinct().joinToString("\n")
        .ifEmpty { "Thao tác với tệp thử thất bại." }

private fun debugSettings(context: Context): String {
    val usb = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    val wifi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Some Android builds do not expose the Wi-Fi debugging setting to apps.
        runCatching { Settings.Global.getString(context.contentResolver, "adb_wifi_enabled") }.getOrNull()
    } else "0"
    val wifiStatus = when (wifi) {
        "1" -> "đang bật"
        "0" -> "đang tắt"
        else -> "xem trong Tùy chọn nhà phát triển"
    }
    return "Gỡ lỗi USB ${if (usb) "đang bật" else "đang tắt"}. Gỡ lỗi Wi-Fi $wifiStatus."
}

private val basicActions = listOf(FixtureAction.INSTALL, FixtureAction.BACKUP, FixtureAction.RESTORE)

private fun FixtureAction.label(): String = when (this) {
    FixtureAction.INSTALL -> "Cài mẫu mod"
    FixtureAction.BACKUP -> "Sao lưu tệp hiện tại"
    FixtureAction.RESTORE -> "Khôi phục bản sao lưu"
    FixtureAction.LIST -> "Liệt kê tệp mẫu"
    FixtureAction.CHECKSUM -> "Kiểm tra SHA-256 của tệp mẫu"
    FixtureAction.CREATE_DIRECTORY -> "Tạo thư mục bản sao"
    FixtureAction.COPY -> "Sao chép tệp mẫu"
    FixtureAction.MOVE_COPY -> "Di chuyển bản sao"
    FixtureAction.DELETE_COPY -> "Xóa tệp sao chép"
}

private fun FixtureAction.completionMessage(): String = when (this) {
    FixtureAction.INSTALL -> "Đã cài mẫu mod và đọc lại tệp thành công."
    FixtureAction.BACKUP -> "Đã sao lưu và kiểm tra bản sao."
    FixtureAction.RESTORE -> "Đã khôi phục và đọc lại tệp thành công."
    FixtureAction.LIST -> "Các tệp mẫu do LunarMod quản lý"
    FixtureAction.CHECKSUM -> "Đã kiểm tra tệp mẫu."
    FixtureAction.CREATE_DIRECTORY -> "Đã chuẩn bị thư mục bản sao."
    FixtureAction.COPY -> "Đã sao chép và kiểm tra nội dung."
    FixtureAction.MOVE_COPY -> "Đã di chuyển bản sao."
    FixtureAction.DELETE_COPY -> "Đã kiểm tra các tệp sao chép."
}
