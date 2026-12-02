package com.hissab.app
import android.app.*
import android.content.*
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

object Sms {
    private val I = RegexOption.IGNORE_CASE
    private val NOTX = Regex("\\b(otp|one time password|verification code|failed|declined|unsuccessful|insufficient|could not|will be debited|to be debited|will be credited|is due|min(?:imum)? due|due on|due date|statement|pre-?approved|eligible|congratulations|apply now|click here|requested money|collect request|has requested|request of)\\b", I)
    private val CR = Regex("\\b(credited|deposited|received|refunded|reversed)\\b|(?<=[\\d.,]\\s?)\\bcr\\b", I)
    private val DR = Regex("\\b(debited|withdrawn|withdrew|spent|paid|purchased|sent|transferred|deducted|charged)\\b|(?<=[\\d.,]\\s?)\\bdr\\b", I)
    private val AMT = Regex("(?:INR|Rs\\.?|₹)[:\\s\\-]*([\\d,]+(?:\\.\\d+)?)", I)
    private val L4 = Regex("\\b(?:a/c|a\\.c|acct?|account|card|ending|ac)\\b\\s*(?:no\\.?|number|ending|with)?\\s*[:\\-]?\\s*[xX*]*\\s*(\\d{3,4})\\b", I)
    private val L4B = Regex("[xX*]{2,}\\s?(\\d{3,4})\\b", I)
    private val REF = Regex("UPI[:/ \\-]*(?:P2[AP]/)?(\\d{9,})|(?:ref(?:erence)?(?: no\\.?)?|utr(?: no\\.?)?|rrn|txn(?: ?id| ?no\\.?)?)[:.\\-\\s#]*(\\d{6,}|[A-Z]{2,5}\\d{6,})", I)
    private val UPI = Regex("\\bupi\\b", I)
    private val BAL = Regex("\\b(avl|available|bal|balance)\\b", I)
    private val PROMO = Regex("\\b(offers?|up ?to|win|discount|coupons?|vouchers?|rewards?|t&cs?|tncs?|apply|avail|spend|get|exclusive|hurry|congrats|limited period|valid (?:till|until)|shop now|book now|no cost emi|pre-?approved|click|download|refer|earn|lucky)\\b|%\\s?off|\\boff\\b|https?:|www\\.|bit\\.ly", I)
    private val PHONE = Regex("^\\+?[\\d\\s-]+$", I)
    private val WS = Regex("\\s+")
    fun senderOk(s: String?): Boolean { val x = (s ?: "").trim(); return !(PHONE.matches(x) || x.endsWith("-P", true)) }
    /** Mirrors the Inbox parser in index.html: a notification is raised only if the message will reach the Inbox. */
    fun accept(s: String?, body: String): Boolean {
        if (!senderOk(s)) return false
        val t = body.replace(WS, " ").trim()
        if (NOTX.containsMatchIn(t) || !AMT.containsMatchIn(t)) return false
        if (!CR.containsMatchIn(t) && !DR.containsMatchIn(t)) return false
        val l4 = L4.containsMatchIn(t) || L4B.containsMatchIn(t)
        val ref = REF.containsMatchIn(t)
        if (!l4 && !ref && !UPI.containsMatchIn(t)) return false
        if (PROMO.containsMatchIn(t) && !(l4 && (BAL.containsMatchIn(t) || ref))) return false
        return true
    }
    fun add(c: Context, s: String, b: String, st: String): Int {
        val sp = c.getSharedPreferences("p", 0); val id = (System.currentTimeMillis() and 0x3fffffff).toInt()
        val a = JSONArray(sp.getString("pend", "[]"))
        a.put(JSONObject().put("id", id).put("s", s).put("b", b).put("t", System.currentTimeMillis()).put("st", st))
        sp.edit().putString("pend", a.toString()).apply(); return id
    }
    fun mark(c: Context, id: Int, st: String): Boolean {
        val sp = c.getSharedPreferences("p", 0); val a = JSONArray(sp.getString("pend", "[]")); var hit = false
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (o.optInt("id") == id) { o.put("st", st); hit = true } }
        if (hit) sp.edit().putString("pend", a.toString()).apply(); return hit
    }
    fun take(c: Context): String {
        val sp = c.getSharedPreferences("p", 0)
        val v = sp.getString("pend", "[]") ?: "[]"
        sp.edit().putString("pend", "[]").apply(); return v
    }
    fun auto(c: Context) = c.getSharedPreferences("p", 0).getBoolean("auto", false)
    fun brief(b: String): String {
        val t = b.replace(WS, " ").trim()
        val amt = AMT.find(t)?.groupValues?.get(1) ?: ""
        val ci = CR.find(t)?.range?.first ?: -1; val di = DR.find(t)?.range?.first ?: -1
        return "\u20B9$amt " + (if (ci >= 0 && (di < 0 || ci < di)) "credited" else "debited")
    }
}

object Notif {
    fun show(c: Context, id: Int, brief: String, auto: Boolean, note: String? = null) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sms", "Bank SMS", NotificationManager.IMPORTANCE_HIGH))
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val edit = PendingIntent.getActivity(c, id + 1, Intent(c, MainActivity::class.java).putExtra("go", if (auto) "txn" else "sms")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val b = Notification.Builder(c, "sms").setSmallIcon(R.drawable.ic_notif).setContentIntent(edit).setAutoCancel(true)
        if (note != null) { b.setContentTitle(brief).setContentText(note).setTimeoutAfter(8000) }
        else if (auto) {
            b.setContentTitle("\u26A1 Auto-added: $brief").setContentText("Shows in Hisaab when you open it. Tap Edit to review.")
            b.addAction(Notification.Action.Builder(0, "Edit", edit).build())
        } else {
            val ok = PendingIntent.getBroadcast(c, id + 2, Intent(c, SmsAction::class.java).putExtra("id", id).putExtra("brief", brief), flags)
            b.setContentTitle("Bank transaction: $brief").setContentText("Approve now, or edit before adding.")
            b.addAction(Notification.Action.Builder(0, "Approve", ok).build())
            b.addAction(Notification.Action.Builder(0, "Edit", edit).build())
        }
        nm.notify(id, b.build())
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val m = Telephony.Sms.Intents.getMessagesFromIntent(i) ?: return
        if (m.isEmpty()) return
        val body = m.joinToString("") { it.messageBody ?: "" }
        val from = m[0].originatingAddress
        if (!Sms.accept(from, body)) return
        val id = Sms.add(c, from ?: "", body, "new")
        Notif.show(c, id, Sms.brief(body), Sms.auto(c))
    }
}

class SmsAction : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", 0); val brief = i.getStringExtra("brief") ?: ""
        val ok = Sms.mark(c, id, "ok")
        Notif.show(c, id, brief, false, if (ok) "\u2714 Approved. Added to your entries when you open Hisaab." else "Already in your Inbox. Open Hisaab to approve.")
    }
}
