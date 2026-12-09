package app.fireplayer.shell

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestTest {
    private fun manifest(): String =
        listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .first { it.exists() }.readText()

    @Test
    fun adbBackupCantCopyTheAppsKeysAndLogins() {
        // App data holds add-on keys, playlist logins and resume entries keyed by provider links.
        assertTrue(manifest().contains("android:allowBackup=\"false\""))
    }
}
