package com.webridge.app.work

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.webridge.app.ui.ShizukuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Shizuku 保活：
 * - 监听 binder 出现/消失与授权结果；
 * - 通过 shell 给本应用加电池优化白名单、待机桶 active、后台 op 允许。
 */
object ShizukuKeeper {

    private const val TAG = "ShizukuKeeper"
    private const val REQUEST_CODE = 4311

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArraySet<(ShizukuState) -> Unit>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var registered = false

    @Volatile
    private var keepAliveWanted = true

    fun init(context: Context) {
        appContext = context.applicationContext
        if (registered) return
        registered = true
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { publish() }
            Shizuku.addBinderDeadListener { publish() }
            Shizuku.addRequestPermissionResultListener { _, grantResult ->
                Log.i(TAG, "permission result: $grantResult")
                publish()
            }
        }.onFailure { Log.w(TAG, "register shizuku listeners failed", it) }
        publish()
    }

    fun state(): ShizukuState = runCatching {
        if (!Shizuku.pingBinder()) {
            ShizukuState.UNAVAILABLE
        } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            ShizukuState.READY
        } else {
            ShizukuState.NEED_PERMISSION
        }
    }.getOrDefault(ShizukuState.UNAVAILABLE)

    fun addListener(listener: (ShizukuState) -> Unit) {
        listeners.add(listener)
        listener(state())
    }

    fun removeListener(listener: (ShizukuState) -> Unit) {
        listeners.remove(listener)
    }

    fun requestPermission() {
        runCatching {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(REQUEST_CODE)
        }.onFailure { Log.w(TAG, "requestPermission failed", it) }
    }

    /** 开启/关闭 Shizuku 保活（命令异步执行，不阻塞调用线程）。 */
    fun apply(keepAlive: Boolean) {
        keepAliveWanted = keepAlive
        scope.launch { applyNow() }
    }

    private fun publish() {
        val state = state()
        listeners.forEach { runCatching { it(state) } }
        if (state == ShizukuState.READY) scope.launch { applyNow() }
    }

    private fun applyNow() {
        val ctx = appContext ?: return
        if (state() != ShizukuState.READY) return
        val pkg = ctx.packageName
        val commands = if (keepAliveWanted) listOf(
            "cmd deviceidle whitelist +$pkg",
            "am set-standby-bucket $pkg active",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow",
        ) else listOf(
            "cmd deviceidle whitelist -$pkg",
            "am set-standby-bucket $pkg default",
            "cmd appops set $pkg RUN_IN_BACKGROUND default",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND default",
        )
        for (command in commands) {
            runCatching { runShell(command) }
                .onFailure { Log.w(TAG, "command failed: $command", it) }
        }
    }

    private fun runShell(command: String): Int {
        val binder = Shizuku.getBinder() ?: return -1
        val service = IShizukuService.Stub.asInterface(binder) ?: return -1
        val process = service.newProcess(arrayOf("sh", "-c", command), null, null)
        try {
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            runCatching { process.outputStream.close() }
            return process.waitFor()
        } finally {
            runCatching { process.destroy() }
        }
    }
}
