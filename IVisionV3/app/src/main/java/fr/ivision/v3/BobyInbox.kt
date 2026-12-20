package fr.ivision.v3

/** Only messages arriving after the first snapshot are eligible. */
internal class BobyInbox {
    private var room:String?=null
    private val seen=LinkedHashSet<String>()
    private val pending=linkedMapOf<String,String>()

    fun update(id:String, messages:List<BeeperDot.Incoming>) {
        val first=room!=id
        if(first) { clear();room=id }
        for(m in messages) {
            if(seen.add(m.id) && !first) pending[m.id]=m.text
            else if(m.id in pending) pending[m.id]=m.text
        }
        while(seen.size>256) seen.remove(seen.first())
        while(pending.size>25) pending.remove(pending.keys.first())
    }
    fun handled(id:String) {
        seen.add(id)
        pending.remove(id)
    }
    fun next():String? {
        val key=pending.keys.firstOrNull() ?: return null
        return pending.remove(key)
    }
    fun clear() { room=null;seen.clear();pending.clear() }
}
