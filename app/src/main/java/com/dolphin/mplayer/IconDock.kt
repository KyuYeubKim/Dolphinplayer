package com.dolphin.mplayer

import android.app.Activity
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import java.util.concurrent.Executors

/**
 * 맨 윗줄 왼쪽의 돌핀 아이콘 자리 (0.98). 떠 있는 아이콘이 차량 버튼을 가리지 않게, D-Player 가 보이는 동안
 * 비워 둔 자리의 위치를 DolphinControl(1.156~)에 알려 아이콘을 거기로 넣는다. 가려지면 원래 끌어 둔 자리로 돌아간다.
 * 예전 DolphinControl 이거나 아이콘을 안 쓰면 자리를 비우지 않는다.
 */
class IconDock(private val a: Activity, private val slot: View, private val canShow: () -> Boolean, private val onSlotChanged: () -> Unit) {

    companion object {
        private val URI: Uri by lazy { Uri.parse("content://com.dolphin.control.car/state") }
        private const val RESEND_MS = 30_000L
        /** 이 프로세스가 죽으면 DolphinControl 이 알아채고 아이콘을 되돌린다 */
        private val token = Binder()
        private val io = Executors.newSingleThreadExecutor()
    }

    private val main = Handler(Looper.getMainLooper())
    private var started = false
    /** 마지막으로 알린 자리 (null = 안 넣음) */
    private var sent: Pair<Int, Int>? = null
    private val loc = IntArray(2)
    // 분할 폭을 바꾸면 크기는 같아도 위치가 달라질 수 있어 그릴 때마다 비교 (바뀐 때만 알림)
    private val preDraw = ViewTreeObserver.OnPreDrawListener { check(); true }
    /** DolphinControl 이 다시 켜졌을 때도 맞게 가끔 다시 알림 */
    private val resend = object : Runnable {
        override fun run() {
            send()
            main.postDelayed(this, RESEND_MS)
        }
    }

    fun start() {
        if (started) return
        started = true
        slot.viewTreeObserver.addOnPreDrawListener(preDraw)
        sent = place()
        resend.run()
    }

    fun stop() {
        if (!started) return
        started = false
        slot.viewTreeObserver.removeOnPreDrawListener(preDraw)
        main.removeCallbacks(resend)
        sent = null
        send()
    }

    private fun place(): Pair<Int, Int>? {
        if (!started || !slot.isShown || slot.width == 0 || !canShow()) return null
        slot.getLocationOnScreen(loc)
        return loc[0] + slot.width / 2 to loc[1] + slot.height / 2
    }

    private fun check() {
        val p = place()
        if (p == sent) return
        sent = p
        send()
    }

    private fun send() {
        val p = sent
        io.execute {
            val r = runCatching {
                a.contentResolver.call(URI, "dock", null, Bundle().apply {
                    putBoolean("on", p != null)
                    putInt("cx", p?.first ?: 0)
                    putInt("cy", p?.second ?: 0)
                    putBinder("token", token)
                })
            }.getOrNull()
            val size = if (r?.getBoolean("ok") == true) r.getInt("size") else 0
            main.post { if (started) setSlot(size) }
        }
    }

    private fun setSlot(size: Int) {
        val vis = if (size > 0) View.VISIBLE else View.GONE
        if (slot.visibility == vis && (size == 0 || slot.layoutParams.width == size)) return
        if (size > 0) slot.layoutParams = slot.layoutParams.apply { width = size }
        slot.visibility = vis
        onSlotChanged()
    }
}
