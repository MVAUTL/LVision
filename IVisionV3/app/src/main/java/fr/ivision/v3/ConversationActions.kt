package fr.ivision.v3

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.util.Patterns
import org.json.JSONArray
import org.json.JSONObject

internal object ConversationActions {
  fun declarations(): JSONArray = JSONArray()
      .put(declaration("ouvrir_boite_mail", "Ouvre la boîte mail. Ne lit pas les messages."))
      .put(declaration("preparer_mail", "Prépare un brouillon sans l’envoyer.",
          "adresse" to "Adresse e-mail ou nom exact du contact", "objet" to "Objet", "texte" to "Corps du mail"))
      .put(declaration("preparer_sms", "Prépare un SMS sans l’envoyer.",
          "numero" to "Numéro ou nom exact du contact", "texte" to "Corps du SMS"))
      .put(declaration("preparer_appel", "Ouvre le composeur sans composer l’appel automatiquement.",
          "numero" to "Numéro ou nom exact du contact"))

  private fun declaration(name: String, description: String, vararg fields: Pair<String, String>): JSONObject {
    val result = JSONObject().put("name", name).put("description", description)
    if (fields.isNotEmpty()) {
      val properties = JSONObject()
      val required = JSONArray()
      fields.forEach { (key, label) ->
        properties.put(key, JSONObject().put("type", "STRING").put("description", label))
        required.put(key)
      }
      result.put("parameters", JSONObject().put("type", "OBJECT")
          .put("properties", properties).put("required", required))
    }
    return result
  }

  suspend fun perform(app: Application, action: String, args: JSONObject, canLaunch: () -> Boolean): JSONObject {
    fun outcome(ok: Boolean, message: String) = JSONObject().put("ok", ok).put("message", message)
    if (!canLaunch()) return outcome(false, "Ouvre IVision V3 sur le Pixel pour continuer.")
    val body = args.optString("texte").take(6000)
    val intent = when (action) {
      "ouvrir_boite_mail" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
      "preparer_mail" -> {
        val recipient = args.optString("adresse").trim()
        val address = validEmail(recipient)
            ?: validEmail(lookup(app, Email.CONTENT_URI, Email.ADDRESS, recipient))
            ?: return outcome(false, "Aucun contact unique. Demande l’adresse e-mail exacte.")
        val subject = args.optString("objet").take(240)
        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(address, "@")}?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}"))
      }
      "preparer_sms", "preparer_appel" -> {
        val recipient = args.optString("numero").trim()
        val number = validNumber(recipient)
            ?: validNumber(lookup(app, Phone.CONTENT_URI, Phone.NUMBER, recipient))
            ?: return outcome(false, "Aucun contact unique. Demande le numéro exact.")
        if (action == "preparer_sms") {
          Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", body)
        } else {
          Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
        }
      }
      else -> return outcome(false, "Action inconnue.")
    }
    return try {
      if (!canLaunch()) return outcome(false, "L’action n’est plus disponible.")
      app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      outcome(true, when (action) {
        "ouvrir_boite_mail" -> "Application mail ouverte."
        "preparer_appel" -> "Composeur ouvert. Valide l’appel dans ton application Téléphone."
        else -> "Brouillon ouvert. Vérifie le destinataire et valide l’envoi dans l’application."
      })
    } catch (_: ActivityNotFoundException) {
      outcome(false, "Aucune application compatible installée.")
    } catch (_: SecurityException) {
      outcome(false, "Android a refusé d’ouvrir cette application.")
    }
  }

  private fun validEmail(value: String?): String? =
      value?.takeIf { Patterns.EMAIL_ADDRESS.matcher(it).matches() }

  private fun validNumber(value: String?): String? =
      value?.replace(Regex("[\\s().-]"), "")?.takeIf { it.matches(Regex("\\+?[0-9]{3,15}")) }

  private suspend fun lookup(app: Application, uri: Uri, column: String, name: String): String? =
      withContext(Dispatchers.IO) {
        if (name.isBlank() || name.length > 200 ||
            app.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) return@withContext null
        try {
          app.contentResolver.query(uri, arrayOf(column), "display_name COLLATE NOCASE = ?", arrayOf(name), null)
              ?.use { cursor ->
                val values = linkedSetOf<String>()
                while (cursor.moveToNext() && values.size < 2) {
                  cursor.getString(0)?.trim()?.takeIf(String::isNotEmpty)?.let(values::add)
                }
                values.singleOrNull()
              }
        } catch (_: SecurityException) {
          null
        }
      }
}
