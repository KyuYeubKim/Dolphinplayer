package com.dolphin.mplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 진단 로그를 텔레그램 봇으로 보내기 (0.99, DolphinControl TelegramNotifier 와 같은 방식).
 * 사용자가 직접 만든 봇 토큰 · 채팅 ID 를 이 앱 안에만 저장하고, [보내기]를 눌렀을 때만 사용자 자신의 대화방으로 보낸다.
 * 토큰은 주소에 들어가므로 기록 · 오류 글에는 예외 종류만 남긴다. 네트워크 함수는 모두 백그라운드 스레드에서.
 */
object Telegram {

    private const val API = "https://api.telegram.org/bot"
    private val main = Handler(Looper.getMainLooper())

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("telegram", Context.MODE_PRIVATE)
    private fun token(c: Context) = sp(c).getString("token", "").orEmpty()
    private fun chat(c: Context) = sp(c).getString("chat", "").orEmpty()

    /** 토큰 · 채팅 ID 가 다 있어 보낼 수 있는지 */
    fun canSend(c: Context) = token(c).isNotEmpty() && chat(c).isNotEmpty()

    fun summary(c: Context): String = when {
        token(c).isEmpty() -> "진단 로그를 받을 봇을 설정하세요. DolphinControl 에서 쓰는 봇을 그대로 써도 됩니다"
        chat(c).isEmpty() -> "채팅 ID가 없습니다 · 눌러서 찾기"
        else -> "설정됨 · 진단 로그를 텔레그램으로 보낼 수 있습니다"
    }

    /** 글을 파일로 보내고 결과를 토스트로 알림 */
    fun sendText(c: Context, name: String, text: String, caption: String) {
        val app = c.applicationContext
        toast(app, "진단 로그를 텔레그램으로 보내는 중…")
        Thread {
            val r = sendDocument(app, name, text.toByteArray(Charsets.UTF_8), caption)
            toast(app, "텔레그램 $r")
        }.start()
    }

    private fun sendDocument(c: Context, name: String, data: ByteArray, caption: String): String = call {
        val b = "----DPlayer" + System.nanoTime()
        val h = open(token(c), "sendDocument")
        h.setRequestProperty("Content-Type", "multipart/form-data; boundary=$b")
        h.outputStream.use { o ->
            part(o, b, "chat_id", chat(c))
            part(o, b, "caption", caption)
            o.write(("--$b\r\nContent-Disposition: form-data; name=\"document\"; filename=\"$name\"\r\n" +
                "Content-Type: text/plain; charset=UTF-8\r\n\r\n").toByteArray())
            o.write(data)
            o.write("\r\n--$b--\r\n".toByteArray())
        }
        result(h)
    }

    private fun sendMessage(token: String, chat: String, text: String): String = call {
        val h = open(token, "sendMessage")
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        h.outputStream.use { it.write("chat_id=${enc(chat)}&text=${enc(text)}".toByteArray()) }
        result(h)
    }

    /** 봇이 최근에 받은 메시지에서 채팅 ID 찾기. 못 찾으면 null 과 이유 */
    private fun findChatId(token: String): Pair<String?, String> = try {
        val h = URL("$API$token/getUpdates").openConnection() as HttpURLConnection
        h.connectTimeout = 8000
        h.readTimeout = 10_000
        try {
            if (h.responseCode != 200) null to "채팅 ID 찾기 실패 HTTP ${h.responseCode}${hint(h.responseCode)}"
            else {
                val arr = JSONObject(h.inputStream.bufferedReader().use { it.readText() }).getJSONArray("result")
                val id = (arr.length() - 1 downTo 0).firstNotNullOfOrNull { i ->
                    val u = arr.getJSONObject(i)
                    (u.optJSONObject("message") ?: u.optJSONObject("my_chat_member"))?.optJSONObject("chat")?.optLong("id")?.toString()
                }
                id to if (id != null) "채팅 ID를 찾았습니다" else "봇이 받은 메시지가 없습니다. 텔레그램에서 봇에게 아무 말이나 보낸 뒤 다시 눌러 주세요"
            }
        } finally {
            h.disconnect()
        }
    } catch (e: Exception) {
        null to "채팅 ID 찾기 실패 (${e.javaClass.simpleName})"
    }

    // ---------- 봇 설정 창 ----------

    /** 토큰 입력(휴대폰 QR 가능) → 채팅 ID 찾기 → 시험 전송. saved 는 저장해서 보낼 수 있게 됐을 때 */
    fun setup(a: Activity, saved: () -> Unit): AlertDialog {
        val d = a.resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, 0)
        }
        box.addView(TextView(a).apply {
            text = "1) 텔레그램 @BotFather 에서 /newbot 으로 봇을 만들고 토큰을 넣으세요. DolphinControl 에서 쓰는 봇이 있으면 그 토큰을 그대로 넣어도 됩니다.\n" +
                "2) 그 봇에게 아무 메시지나 보낸 뒤 [채팅 ID 찾기]를 누르세요.\n" +
                "3) [시험 전송]으로 메시지가 오는지 확인하고 [저장]을 누르세요."
            textSize = 15f
        })
        fun field(hintText: String, value: String) = EditText(a).apply {
            hint = hintText
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(value)
            box.addView(this)
        }
        val token = field("봇 토큰 (예: 123456:ABC...)", token(a))
        val chat = field("채팅 ID (자동으로 찾기)", chat(a))
        fun tokenText() = token.text.toString().filterNot { it.isWhitespace() }
        fun chatText() = chat.text.toString().trim()
        fun find() {
            if (tokenText().isEmpty()) return toast(a, "봇 토큰을 먼저 넣어 주세요")
            toast(a, "채팅 ID 찾는 중…")
            val t = tokenText()
            Thread {
                val (id, msg) = findChatId(t)
                main.post { if (id != null) chat.setText(id) }
                toast(a, msg)
            }.start()
        }
        fun button(label: String, onClick: () -> Unit) = Button(a).apply {
            text = label
            isAllCaps = false
            textSize = 17f
            minHeight = (56 * d).toInt()
            setOnClickListener { onClick() }
        }
        box.addView(button("휴대폰으로 넣기 (QR 코드)") {
            phoneInput(a) { t, c ->
                if (t.isNotEmpty()) token.setText(t)
                if (c.isNotEmpty()) chat.setText(c)
                if (c.isEmpty() && t.isNotEmpty()) find() else toast(a, "휴대폰에서 받았습니다")
            }
        })
        val row = LinearLayout(a)
        val half = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        row.addView(button("채팅 ID 찾기") { find() }, half())
        row.addView(button("시험 전송") {
            val t = tokenText()
            val c = chatText()
            if (t.isEmpty() || c.isEmpty()) toast(a, "봇 토큰과 채팅 ID를 먼저 넣어 주세요")
            else Thread { toast(a, "텔레그램 " + sendMessage(t, c, "✅ D-Player 알림 시험입니다")) }.start()
        }, half())
        box.addView(row)
        return AlertDialog.Builder(a).setTitle("텔레그램 봇 설정")
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.close, null)
            .setPositiveButton("저장") { _, _ ->
                sp(a).edit().putString("token", tokenText()).putString("chat", chatText()).apply()
                saved()
            }
            .show()
    }

    /** 차에서는 긴 토큰을 치기 어려워 휴대폰으로 QR 을 찍어 넣는다 (같은 Wi-Fi 일 때) */
    private fun phoneInput(a: Activity, got: (String, String) -> Unit) {
        var dlg: AlertDialog? = null
        val pi = PhoneInput("D-Player · 텔레그램 봇",
            PhoneInput.Field("token", "봇 토큰", "BotFather 가 준 토큰을 붙여 넣으세요 (예: 123456:ABC...)", true),
            PhoneInput.Field("chat", "채팅 ID (비워 두면 차에서 자동으로 찾음)", "선택", false))
        val url = pi.start { f ->
            runCatching { dlg?.dismiss() }
            got(f["token"].orEmpty().filterNot { it.isWhitespace() }, f["chat"].orEmpty().trim())
        }
        if (url == null) {
            AlertDialog.Builder(a).setTitle("Wi-Fi 연결 필요")
                .setMessage("휴대폰과 차가 같은 Wi-Fi 에 있어야 합니다.\n\n1) 휴대폰에서 핫스팟을 켜고\n2) 차 설정 → Wi-Fi 에서 그 핫스팟에 연결한 뒤\n3) 다시 눌러 주세요.")
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val d = a.resources.displayMetrics.density
        val size = (240 * d).toInt()
        val v = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        }
        v.addView(ImageView(a).apply { setImageBitmap(PhoneInput.qr(url, size)) }, LinearLayout.LayoutParams(size, size))
        v.addView(TextView(a).apply {
            text = "휴대폰 카메라로 QR 을 찍어 페이지를 열고, 토큰을 붙여 넣은 뒤 [차로 보내기]를 누르세요.\n" +
                "휴대폰과 차가 같은 Wi-Fi 에 있어야 합니다 · 5분 뒤 닫힘\n\n$url"
            textSize = 15f
        })
        dlg = AlertDialog.Builder(a).setTitle("휴대폰으로 넣기").setView(ScrollView(a).apply { addView(v) })
            .setNegativeButton(R.string.close, null)
            .setOnDismissListener { pi.stop() }
            .show()
    }

    // ---------- 내부 ----------

    private fun open(token: String, method: String) = (URL("$API$token/$method").openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 20_000
        doOutput = true
        requestMethod = "POST"
    }

    private fun part(o: OutputStream, b: String, name: String, value: String) =
        o.write("--$b\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())

    private fun result(h: HttpURLConnection): String {
        val code = h.responseCode
        h.disconnect()
        return if (code == 200) "전송 완료" else "전송 실패 HTTP $code${hint(code)}"
    }

    private fun hint(code: Int) = when (code) {
        401, 404 -> " (토큰 확인)"
        400, 403 -> " (채팅 ID 확인 · 봇에게 먼저 메시지를 보내야 함)"
        else -> ""
    }

    private inline fun call(f: () -> String): String =
        try { f() } catch (e: Exception) { "전송 실패 (${e.javaClass.simpleName})" }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun toast(c: Context, msg: String) {
        main.post { Toast.makeText(c.applicationContext, msg, Toast.LENGTH_LONG).show() }
    }
}
