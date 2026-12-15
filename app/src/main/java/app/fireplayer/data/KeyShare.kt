package app.fireplayer.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import app.fireplayer.titles.TitleService
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * One TMDB API key for FirePlayer and Glass Home: typed in either, both use it, and each says so. Each app keeps its own
 * copy with the time it was saved ([KeyStore.savedAt]); when they talk, the newer one wins (two copies of the same age,
 * such as two saved before this existed, go to FirePlayer's), and an empty one never wins: a key, once saved, stays.
 *
 * They talk through each other's provider, method [METHOD]: FirePlayer calls Glass Home's
 * (content://app.glasshome.launcher.keys) as Home opens and right after a key is saved in Settings; Glass Home calls
 * FirePlayer's ([app.fireplayer.history.ContinueProvider], the one its Continue Watching comes from) when its Home comes
 * back and right after a key is saved there. The caller sends its copy, the other keeps the winner and answers with it,
 * and the caller keeps it too. Neither sends its key to, or answers, anything but the other app as its developer signed
 * it (each checks the other's signing certificate). The key itself is never logged.
 */
object KeyShare {
    const val METHOD = "tmdb_key_sync"
    const val EXTRA_KEY = "key"
    const val EXTRA_AT = "at"
    const val GLASS_HOME = "app.glasshome.launcher"
    const val GLASS_HOME_AUTHORITY = "app.glasshome.launcher.keys"
    /** SHA-256 of the certificate Glass Home's releases are signed with. */
    const val GLASS_HOME_CERT = "65e2f2f1fe359d8b3c419a89b603c5cbd897cccfab3b749d8d59f7394c893475"
    private const val TAG = "FirePlayerKeyShare"

    /** A copy of the key ("" for none) and when it was saved (0: not known, saved before this existed). */
    class Shared(key: String?, at: Long) {
        val key: String = key?.trim().orEmpty()
        val at: Long = at.coerceAtLeast(0L)
        val isSet: Boolean get() = key.isNotEmpty()

        fun same(o: Shared): Boolean = key == o.key && at == o.at
    }

    /** Whether [pkg], as installed, is signed with the certificate [sha256] names. Tests replace it. */
    fun interface Trust {
        fun signedBy(context: Context, pkg: String, sha256: String): Boolean
    }

    @Volatile
    var trust: Trust = Trust(::signedBy)

    /**
     * The copy both keep: an empty one never wins; of two keys, the newer; of two the same age, FirePlayer's. The same
     * key saved at two times is kept with the later time.
     */
    fun winner(fireplayer: Shared, glassHome: Shared): Shared = when {
        !glassHome.isSet -> fireplayer
        !fireplayer.isSet -> glassHome
        fireplayer.key == glassHome.key -> if (fireplayer.at >= glassHome.at) fireplayer else glassHome
        glassHome.at > fireplayer.at -> glassHome
        else -> fireplayer
    }

    /** FirePlayer's copy: the key Settings saved, with when it was saved. */
    fun own(context: Context): Shared {
        val keys = KeyStore.of(context)
        return Shared(keys[KeyStore.Key.TMDB], keys.savedAt(KeyStore.Key.TMDB))
    }

    /**
     * Glass Home is installed, is the one its developer signed, and its provider is its own: there to share the key
     * with (whether or not it has one). One PackageManager look, fine on the main thread.
     */
    fun glassHomeTrusted(context: Context): Boolean = try {
        val p = context.packageManager.resolveContentProvider(GLASS_HOME_AUTHORITY, 0)
        p != null && p.packageName == GLASS_HOME && trust.signedBy(context, GLASS_HOME, GLASS_HOME_CERT)
    } catch (e: RuntimeException) {
        false
    }

    /**
     * FirePlayer's copy and Glass Home's made one (off the main thread): Glass Home is sent FirePlayer's, keeps the
     * winner and answers with it, and FirePlayer keeps it too. The copy FirePlayer now has if it changed here, else null
     * (the same, Glass Home not installed, or not answering: an older one doesn't know the method).
     */
    fun sync(context: Context): Shared? {
        val app = context.applicationContext
        if (!glassHomeTrusted(app)) return null
        val mine = own(app)
        val sent = Bundle().apply {
            putString(EXTRA_KEY, mine.key)
            putLong(EXTRA_AT, mine.at)
        }
        val answer = try {
            app.contentResolver.call(Uri.parse("content://$GLASS_HOME_AUTHORITY"), METHOD, null, sent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Glass Home didn't answer: ${e.javaClass.simpleName}")
            null
        } ?: return null
        val theirs = Shared(answer.getString(EXTRA_KEY, ""), answer.getLong(EXTRA_AT, 0L))
        return adopt(app, theirs)
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "FirePlayerKeyShare").apply { isDaemon = true } }

    /**
     * [sync] on a thread of its own: as Home opens, and right after a key is saved in Settings (Glass Home is given it
     * at once). [then] is told, on that thread, the copy FirePlayer now has if it changed (else null).
     */
    fun syncLater(context: Context, then: (Shared?) -> Unit = {}) {
        val app = context.applicationContext
        worker.execute { then(runCatching { sync(app) }.getOrNull()) }
    }

    /**
     * A copy sent to FirePlayer's provider by [caller]: when that's Glass Home as its developer signed it, FirePlayer
     * keeps the winner and answers with it; anything else gets null, and nothing is kept.
     */
    fun answerFrom(context: Context, caller: String?, sent: Bundle?): Bundle? {
        if (sent == null || !accepts(caller) { trust.signedBy(context, GLASS_HOME, GLASS_HOME_CERT) }) return null
        val theirs = Shared(sent.getString(EXTRA_KEY, ""), sent.getLong(EXTRA_AT, 0L))
        val kept = adopt(context, theirs) ?: winner(own(context), theirs)
        return Bundle().apply {
            putString(EXTRA_KEY, kept.key)
            putLong(EXTRA_AT, kept.at)
        }
    }

    /**
     * Keeps [kept] if it isn't what FirePlayer has, as a key saved in Settings is kept (the title server is given it,
     * and starts looking TiviMate's titles up with it when they're on). The copy now kept, or null for no change.
     */
    private fun adopt(context: Context, theirs: Shared): Shared? {
        // FirePlayer's copy read again here (a key may have been typed in Settings meanwhile), and kept against it.
        val (mine, got) = synchronized(this) {
            val mine = own(context)
            mine to adoptInto(KeyStore.of(context), mine, winner(mine, theirs))
        }
        if (got == null) return null
        if (got.key != mine.key) runCatching { TitleService.start(context, Prefs(context).tivimateTitles) }
        return got
    }

    /** Only Glass Home ([caller]), and only as its developer signed it ([signed], asked only then). */
    internal fun accepts(caller: String?, signed: () -> Boolean): Boolean = caller == GLASS_HOME && signed()

    /** [kept] saved in [store] with its own time when it isn't [mine] (and isn't empty): it, else null. */
    internal fun adoptInto(store: KeyStore, mine: Shared, kept: Shared): Shared? {
        if (!kept.isSet || kept.same(mine)) return null
        return if (store.saveShared(KeyStore.Key.TMDB, kept.key, kept.at)) kept else null
    }

    /** The installed package's signing certificate (each, if it has several) is the one [sha256] names. */
    @Suppress("DEPRECATION")
    fun signedBy(context: Context, pkg: String, sha256: String): Boolean = try {
        val pm = context.packageManager
        val signers = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        }
        val md = MessageDigest.getInstance("SHA-256")
        !signers.isNullOrEmpty() && signers.all { hex(md.digest(it.toByteArray())) == sha256 }
    } catch (e: Exception) {
        false
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
