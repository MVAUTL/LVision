package fr.ivision.v3

internal object SmartNotifications {
    private val accents = Regex("""\p{M}+""")
    private fun normalized(s:String) = java.text.Normalizer.normalize(s.lowercase(),java.text.Normalizer.Form.NFD).replace(accents,"")
    private val secret = Regex("""(?i)\b(code|otp|pin|password|passcode|mot de passe|verification|authentification|connexion securisee|2fa|identifiant)\b|(?<!\d)(?:\d[ -]?){4,8}(?!\d)""")
    private val ad = Regex("""(?i)\b(promo(?:tion)?s?|newsletter|soldes|desabonner|unsubscribe|offre speciale|publicite|reduction|black friday)\b""")
    private val urgent = Regex("""(?i)\b(urgent[e]?|urgence|sos|au secours|rappelle[- ]moi|rappeler rapidement|des que possible|des que tu peux|annulee?s?|reportee?s?|retard|incident|imprevu|quai modifie|asap|cancelled|delayed)\b""")
    private val link = Regex("""(?i)(?:https?://|www\.)\S+""")
    private val spaces = Regex("""\s+""")
    private fun clean(s:String) = s.replace(link," lien ").replace("*","").replace(spaces," ").trim()

    data class Notice(val speech:String, val priority:Int)
    fun classify(category:String?, importance:Int, starred:Boolean, app:String, title:String, body:String):Notice? {
        if (importance < 3 || category !in setOf("msg","email","event","reminder","missed_call","alarm")) return null
        val content = normalized(clean("$title $body"))
        if (content.isEmpty() || secret.containsMatchIn(content) || ad.containsMatchIn(content)) return null
        val score = when {
            category=="missed_call" || category=="alarm" || urgent.containsMatchIn(content) -> 3
            starred || category=="event" || category=="reminder" -> 2
            AlertRules.important(category,importance,false) -> 1
            else -> return null
        }
        val label = when(category) {
            "missed_call" -> "Appel manqué"
            "event","reminder" -> "Rappel"
            "alarm" -> "Alarme"
            else -> clean(app).ifBlank { "Notification" }
        }
        val text = clean(body).let { if (it.length<=190) it else it.take(190).substringBeforeLast(' ')+"…" }
        val spoken = listOf(label,clean(title).take(80),text).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        return Notice(spoken.joinToString(". "),score)
    }
}

internal class NotificationQueue {
    private data class Entry(val notice:SmartNotifications.Notice,val time:Long)
    private val entries=linkedMapOf<String,Entry>()
    private val recent=linkedMapOf<String,Long>()
    fun clear() { entries.clear(); recent.clear() }
    fun remove(key:String) { entries.remove(key) }
    fun offer(key:String, notice:SmartNotifications.Notice, now:Long) {
        recent.entries.removeAll {now-it.value>60000}
        if (notice.speech in recent || entries.values.any { it.notice.speech==notice.speech }) return
        entries[key]=Entry(notice,now)
        if(entries.size>8) entries.remove(entries.minBy { it.value.notice.priority }.key)
    }
    fun hasPending()=entries.isNotEmpty()
    fun poll(now:Long):String? {
        entries.entries.removeAll { now-it.value.time>120000 }
        val top=entries.filterValues { now-it.time>=1200 }.maxByOrNull { it.value.notice.priority } ?: return null
        entries.remove(top.key)
        val text=top.value.notice.speech
        if(recent.size>=32) recent.remove(recent.keys.first())
        recent[text]=now
        return text
    }
}
