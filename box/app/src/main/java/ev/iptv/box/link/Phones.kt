package ev.iptv.box.link

import java.security.MessageDigest
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

interface Store { fun read(): String; fun write(text: String) }

/** Goes on when nothing can be written, as on a full disk: what is on the TV matters more. [failed] hears of it. */
class Careful(private val store: Store, private val failed: () -> Unit) : Store by store {
    override fun write(text: String) = try { store.write(text) } catch (e: java.io.IOException) { failed() }
}

data class Phone(val id: String, val name: String)

/** The paired phones. Only a hash of each token is kept, so the file alone opens nothing. */
class Phones(private val store: Store) {
    data class Added(val id: String, val token: String)

    private val byHash = LinkedHashMap<String, Phone>()

    init {
        try {
            val a = JSONArray(store.read().ifEmpty { "[]" })
            for (i in 0 until a.length()) a.getJSONObject(i).run { byHash[getString("hash")] = Phone(getString("id"), getString("name")) }
        } catch (e: JSONException) { byHash.clear() }
    }

    @Synchronized fun add(name: String): Added {
        val clean = name.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(40).ifEmpty { "Telefon" }
        val added = Added(Pairing.secret(6), Pairing.secret(32))
        byHash[hash(added.token)] = Phone(added.id, clean)
        save()
        return added
    }

    @Synchronized fun check(token: String): Phone? = byHash[hash(token)]
    @Synchronized fun all(): List<Phone> = byHash.values.toList()
    @Synchronized fun remove(id: String): Boolean = byHash.values.removeAll { it.id == id }.also { if (it) save() }

    private fun save() {
        val a = JSONArray()
        for ((h, p) in byHash) a.put(JSONObject().put("hash", h).put("id", p.id).put("name", p.name))
        store.write(a.toString())
    }

    private fun hash(token: String) = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
}
