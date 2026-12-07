package dev.xiwei.app.engine

import android.app.Service
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/**
 * Python 引擎单独跑在 :engine 进程里（清单里声明）。引擎自己的 2 秒限时碰上 C 层的长计算停不下来，
 * 这时 App 直接结束这个进程再开一个，界面和账本都在主进程里，不受影响。
 * 消息：WARM 只导入引擎（冷启动要导 SymPy），CALL 带 name、args 调 xiwei.api.call；回信 arg1 是请求号、arg2 是本进程号。
 */
class EngineService : Service() {
    private val worker = HandlerThread("engine").apply { start() }
    private val inbox by lazy { Messenger(Handler(worker.looper, ::handle)) }
    private val api by lazy { Python.getInstance().getModule("xiwei.api") }

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
    }

    override fun onBind(intent: Intent): IBinder = inbox.binder

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
    }

    private fun handle(msg: Message): Boolean {
        val name = msg.data.getString(NAME)
        val out =
            when {
                msg.what == WARM -> api.let { "" } // 只把引擎导入进来，不算题
                name == STALL && debuggable -> stall()
                else -> api.callAttr("call", name, msg.data.getString(ARGS)).toString()
            }
        val reply = Message.obtain(null, msg.what, msg.arg1, Process.myPid())
        reply.data = Bundle().apply { putString(OUT, out) }
        try {
            msg.replyTo.send(reply)
        } catch (_: RemoteException) {
            // 主进程已经不等了（被系统收走或已经结束这次调用）
        }
        return true
    }

    private val debuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** 只给模拟器测试用：3 的一亿次方在 C 层要算一分多钟，用来验证卡住时能结束进程、换一个继续算。 */
    private fun stall(): String = Python.getInstance().builtins.callAttr("pow", 3, 100_000_000).let { "" }

    companion object {
        const val WARM = 0
        const val CALL = 1
        const val NAME = "name"
        const val ARGS = "args"
        const val OUT = "out"
        const val STALL = "_stall"
    }
}
