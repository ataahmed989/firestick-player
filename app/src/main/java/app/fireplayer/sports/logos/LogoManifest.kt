package app.fireplayer.sports.logos

import app.fireplayer.sports.League
import app.fireplayer.sports.PrunedJson
import app.fireplayer.ui.Refused
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Reader
import java.io.StringReader

/**
 * What a logo pack's index says: whose logo is which of its files ([files], paths beneath the pack's folder; many
 * share one), of whom it says it has none ([missing]) and how much of it can't be anybody's ([rejected]).
 *
 * `index.json` has, for each competition's key, its teams by the feed's id, and "league" for the competition itself,
 * each with a "file" ("" for none) and, if it likes, the "league" and "id" said again. Its other fields (names, where
 * a picture came from) are passed over: nothing is ever fetched. `competitions.json`, where there is one, lists
 * [key, the feed's path, name] of each; a key that means another competition there takes none of its logos along.
 */
class LogoManifest private constructor(val files: Map<LogoKey, String>, val missing: Int, val rejected: Int) {

    companion object {
        private val EVERY = PrunedJson.Fields(every = true)
        /** What an entry may also say, for people to read. */
        private val PASSED = setOf("name", "source", "plate", "fallback", "variant")

        fun read(index: Reader, competitions: String?): LogoManifest = try {
            read(PrunedJson(index, EVERY, drop = ::pass).readObject(), competitions?.let(::others).orEmpty())
        } catch (e: Refused) {
            throw e
        } catch (e: IOException) {
            throw Refused("The logo pack's index can't be read.")
        }

        /** Whether a field is passed over. One said twice in the same place could mean either: neither is taken. */
        private fun pass(into: JSONObject, name: String): Boolean {
            if (into.has(name)) throw Refused("The logo pack's index says something twice.")
            return name in PASSED
        }

        private fun read(index: JSONObject, others: Set<String>): LogoManifest {
            val files = HashMap<LogoKey, String>()
            var missing = 0
            var rejected = 0
            for (key in index.keys()) {
                val teams = index.optJSONObject(key) ?: continue
                val league = League.of(key).takeIf { key !in others }
                for (id in teams.keys()) {
                    val entry = teams.optJSONObject(id)
                    val whose = league?.let { LogoKey.of(it, id) }
                    val file = entry?.opt("file") as? String ?: ""
                    val path = SafeZip.path(file)
                    when {
                        whose == null || entry == null || !entry.says("league", key) || !entry.says("id", id) -> rejected++
                        file.isEmpty() -> missing++
                        path == null -> rejected++
                        else -> files[whose] = path
                    }
                }
            }
            if (files.isEmpty()) throw Refused("That logo pack has no logos FirePlayer can use.")
            return LogoManifest(files, missing, rejected)
        }

        /** Whether it says [what] by [name], or nothing. */
        private fun JSONObject.says(name: String, what: String): Boolean = opt(name)?.let { it.toString() == what } ?: true

        /** The keys that [competitions] gives to other competitions than FirePlayer's. */
        private fun others(competitions: String): Set<String> {
            val list: JSONArray = PrunedJson(StringReader("{\"all\":$competitions}"), EVERY).readObject().optJSONArray("all") ?: return emptySet()
            return (0 until list.length()).mapNotNull { list.optJSONArray(it) }
                .filter { League.of(it.optString(0))?.path != it.optString(1) }.mapTo(HashSet()) { it.optString(0) }
        }
    }
}
