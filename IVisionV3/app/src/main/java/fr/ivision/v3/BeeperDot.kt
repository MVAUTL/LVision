package fr.ivision.v3

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object BeeperDot {
  const val READ = "com.beeper.android.permission.READ_PERMISSION"
  const val SEND = "com.beeper.android.permission.SEND_PERMISSION"
  private const val BEEPER_PACKAGE = "com.beeper.android"
  private const val AUTHORITY = "com.beeper.api"
  private val base by lazy { Uri.parse("content://$AUTHORITY") }
  private val bobyName = Regex("""(?:^|[^\p{L}\p{N}])boby(?:$|[^\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

  data class Chat(val id: String, val title: String, val protocol: String)
  data class Incoming(val id: String, val text: String)

  private val wake = Regex("""^\s*(?:dis\s+|hey\s+)?(?:boby|bobby)(?=$|[^\p{L}\p{N}])""",
      RegexOption.IGNORE_CASE)

  fun voiceRequest(transcript: String): String? =
      wake.find(transcript)?.let { transcript.substring(it.range.last + 1).trimStart(' ', ',', '.', ':', '!', '?', '—').trim() }

  private val shortExits = setOf("exit", "retour", "stop", "fin", "au revoir", "c'est fini",
      "on arrete", "annule", "annuler", "sors", "sortir", "quitte", "quitter", "arrete")
  private val stopBoby = Regex(
      """(?:stop|sors|sortir|quitte|quitter|ferme|arrete|arreter|desactive|desactiver)(?: le| du| la)?(?: mode)? (?:boby|bobby|dot|conversation)""",
  )
  private val resumeVision = Regex(
      """(?:active|activer|reactive|reactiver|reprends|reprendre|retour|reviens|revenir|repasse|repasser)(?: le| au| en| sur| a)?(?: mode)? vision""",
  )

  fun isExitCommand(transcript: String): Boolean {
    val clean = java.text.Normalizer.normalize(transcript, java.text.Normalizer.Form.NFD)
        .lowercase(java.util.Locale.FRENCH)
        .replace(Regex("""\p{M}+"""), "")
        .replace('’', '\'')
        .replace(Regex("""[^\p{L}\p{N}']+"""), " ")
        .trim()
        .replace(Regex("^(?:ok|bon|allez) "), "")
        .replace(Regex(" (?:s'il te plait|s il te plait|merci)$"), "")
    return clean in shortExits || stopBoby.matches(clean) || resumeVision.matches(clean)
  }

  private val phoneAction = Regex("""^\[\[IVISION_APPEL:\s*([^\[\]\r\n]{1,120})]]$""")

  data class ReplyContent(val text: String, val callRecipient: String?)

  fun replyContent(message: String): ReplyContent {
    val lines = message.lines()
    val actions = lines.mapNotNull { phoneAction.matchEntire(it.trim())?.groupValues?.get(1)?.trim() }
    val spoken = lines.filterNot { phoneAction.matches(it.trim()) }.joinToString("\n").trim()
    return ReplyContent(spoken, actions.singleOrNull()?.takeIf(String::isNotBlank))
  }

  fun spoken(message:String):String = replyContent(message).text
      .replace(Regex("[*#_`]+"),"").trim()

  fun withGlassesContext(message: String): String =
      "Je te parle depuis IVision avec mes lunettes connectées. " +
          "Réponds en français pour une lecture à voix haute, en deux ou trois phrases courtes, " +
          "sans mise en forme ni lecture d’URL. Si une action exige mon accord, indique-le clairement.\n\n" +
          "Pour une demande explicite d’appel téléphonique sur mon Pixel, propose le destinataire " +
          "en ajoutant une ligne exacte [[IVISION_APPEL: nom du contact ou numéro]]. " +
          "Ne mets qu’un seul destinataire et n’invente aucun numéro. IVision te laisse préparer l’appel " +
          "et je le valide dans Téléphone. Ne prétends pas avoir passé l’appel.\n\n" +
          "Ma demande : $message"

  suspend fun incoming(context: Context, roomId: String): List<Incoming> = withContext(Dispatchers.IO) {
    requireProvider(context)
    val uri = base.buildUpon().appendPath("messages")
        .appendQueryParameter("roomIds", roomId)
        .appendQueryParameter("limit", "25")
        .build()
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      val room = cursor.getColumnIndexOrThrow("roomId")
      val id = cursor.getColumnIndexOrThrow("originalId")
      val own = cursor.getColumnIndexOrThrow("isSentByMe")
      val deleted = cursor.getColumnIndexOrThrow("isDeleted")
      val text = cursor.getColumnIndexOrThrow("text_content")
      val time = cursor.getColumnIndexOrThrow("timestamp")
      buildList {
        while (cursor.moveToNext()) {
          if (cursor.getString(room) != roomId || cursor.getInt(own) != 0 || cursor.getInt(deleted) != 0) continue
          val message = cursor.getString(text).orEmpty().trim()
          val key = cursor.getString(id).orEmpty()
          if (message.isNotEmpty() && key.isNotEmpty()) {
            add(cursor.getLong(time) to Incoming(key, message))
          }
        }
      }.sortedBy { it.first }.map { it.second }.distinctBy { it.id }
    } ?: throw IOException("Beeper returned no message cursor")
  }

  fun selectedId(context: Context): String? =
      context.getSharedPreferences("beeper_dot", Context.MODE_PRIVATE).getString("room", null)

  fun select(context: Context, chat: Chat) {
    context.getSharedPreferences("beeper_dot", Context.MODE_PRIVATE)
        .edit().putString("room", chat.id).apply()
  }

  suspend fun findBoby(context: Context): List<Chat> = withContext(Dispatchers.IO) {
    requireProvider(context)
    val chats = mutableListOf<Chat>()
    for (offset in 0 until 500 step 100) {
      val page = query(context, "limit" to "100", "offset" to offset.toString())
      chats += page.filter { it.protocol == "chatgpt-dots" && bobyName.containsMatchIn(it.title) }
      if (page.size < 100) break
    }
    chats.distinctBy { it.id }
  }

  suspend fun verify(context: Context, roomId: String) = withContext(Dispatchers.IO) {
    requireProvider(context)
    val target = try {
      query(context, "roomIds" to roomId, "limit" to "1").singleOrNull()
    } catch (failure: RuntimeException) {
      throw DotFailure("Beeper n’a pas pu vérifier la conversation de Boby (${failure.javaClass.simpleName}).")
    }
    if (target?.id != roomId || target.protocol != "chatgpt-dots" || !bobyName.containsMatchIn(target.title)) {
      throw DotFailure("La conversation de Boby a changé. Sélectionne-la à nouveau.")
    }
  }

  suspend fun send(context: Context, roomId: String, message: String) = withContext(Dispatchers.IO) {
    verify(context,roomId)
    val uri = base.buildUpon().appendPath("messages")
        .appendQueryParameter("roomId", roomId)
        .appendQueryParameter("text", message)
        .build()
    val result = try {
      context.contentResolver.insert(uri, ContentValues())
    } catch (failure: SecurityException) {
      throw DotFailure("Beeper a refusé l’autorisation d’envoi. Vérifie les permissions d’IVision.")
    } catch (failure: RuntimeException) {
      throw DotFailure("Beeper n’a pas confirmé l’envoi (${failure.javaClass.simpleName}). Vérifie la conversation avant de réessayer.")
    }
    if (result?.getQueryParameter("roomId") != roomId ||
        result.getQueryParameter("messageId").isNullOrBlank()) {
      throw DotFailure("Beeper n’a pas confirmé l’envoi. Vérifie la conversation avant de réessayer.")
    }
  }

  private fun requireProvider(context: Context) {
    val provider = context.packageManager.resolveContentProvider(AUTHORITY, 0)
    if (provider?.packageName != BEEPER_PACKAGE) {
      throw DotFailure("L’API Android de Beeper est indisponible. Vérifie que Beeper est installé et à jour.")
    }
  }

  private fun query(context: Context, vararg parameters: Pair<String, String>): List<Chat> {
    val uri = base.buildUpon().appendPath("chats").apply {
      for ((key, value) in parameters) appendQueryParameter(key, value)
    }.build()
    return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      val id = cursor.getColumnIndexOrThrow("roomId")
      val title = cursor.getColumnIndexOrThrow("title")
      val protocol = cursor.getColumnIndexOrThrow("protocol")
      buildList {
        while (cursor.moveToNext()) {
          add(Chat(cursor.getString(id).orEmpty(), cursor.getString(title).orEmpty(),
              cursor.getString(protocol).orEmpty()))
        }
      }
    }?.filter { it.id.isNotBlank() } ?: throw IOException("Beeper returned no chat cursor")
  }
}
