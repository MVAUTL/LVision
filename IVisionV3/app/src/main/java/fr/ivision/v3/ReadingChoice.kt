package fr.ivision.v3

internal object ReadingChoice {
    fun index(texts:List<String>):Int {
        val normalized=texts.map { it.lowercase().filter(Char::isLetterOrDigit) }
        return normalized.indices.filter { i ->
            val t=normalized[i]
            t.isNotEmpty() && (t.length>=9 || normalized.count { it==t }>=2)
        }.maxByOrNull { normalized[it].length } ?: -1
    }
}
