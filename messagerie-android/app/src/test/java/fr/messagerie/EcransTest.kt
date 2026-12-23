package fr.messagerie

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

open class AppliTest : Application(), Configuration.Provider {
    override val workManagerConfiguration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        listOf("messagerie", "demo").forEach { getSharedPreferences(it, 0).edit().clear().commit() }
    }
}

class AppliAvecLigne : AppliTest() {
    override fun onCreate() {
        super.onCreate()
        Reglages(this).ligne = Ligne("x", "0033972100000")
    }
}

/** Parcours dans l'appli ; les captures vont dans app/build/captures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w411dp-h891dp-420dpi", application = AppliTest::class)
class EcransTest {
    @get:Rule val regle = createAndroidComposeRule<MainActivity>()

    private fun capture(nom: String) {
        regle.waitForIdle()
        val v = regle.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        regle.runOnUiThread { v.draw(Canvas(b)) }
        val f = File("build/captures/$nom.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun attendre(t: String) = regle.waitUntil(5000) { regle.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @Test fun demonstration() {
        capture("1-accueil")
        regle.onNodeWithText("Essayer avec des exemples").performClick()
        attendre("06 39 98 01 12")
        capture("2-messages")
        regle.runOnUiThread {
            val vue = androidx.lifecycle.ViewModelProvider(regle.activity)[Vue::class.java]
            vue.reglages.fichier(1).writeBytes(Micro.wav(ByteArray(32000)))
            org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
                org.robolectric.shadows.util.DataSource.toDataSource(vue.reglages.fichier(1).path),
                org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(7000, 0),
            )
        }
        regle.mainClock.autoAdvance = false
        regle.onNodeWithText("06 39 98 01 12").performClick()
        regle.mainClock.advanceTimeBy(1000)
        regle.onNodeWithText("Texte").performClick()
        regle.waitUntil(5000) { regle.mainClock.advanceTimeByFrame(); regle.onAllNodesWithText("Salut, c'est Camille", substring = true).fetchSemanticsNodes().isNotEmpty() }
        regle.mainClock.autoAdvance = true
        regle.onNodeWithContentDescription("Pause").performClick()
        capture("3-lecture")
        regle.onNodeWithText("Rappeler").performClick()
        assertEquals("tel:%2B33639980112", shadowOf(regle.activity).nextStartedActivity.let { i ->
            generateSequence(i) { shadowOf(regle.activity).nextStartedActivity }.first { it.action == Intent.ACTION_DIAL }.dataString
        })
        regle.onNodeWithText("Supprimer").performClick()
        regle.onNodeWithText("Garder").assertExists()
        regle.onAllNodesWithText("Supprimer").onLast().performClick()
        regle.waitUntil(5000) { regle.onAllNodesWithText("06 39 98 01 12").fetchSemanticsNodes().isEmpty() }
        regle.onNodeWithContentDescription("Réglages").performClick()
        capture("4-reglages")
    }

    @Test fun leNumeroDeRetourSurvitALaDeconnexion() {
        val r = Reglages(ApplicationProvider.getApplicationContext())
        r.ancienne("RED", "+33600000000")
        r.demo = true
        r.toutEffacer()
        assertFalse(r.demo)
        assertEquals("+33600000000", r.ancienne("RED"))
    }

    @Test fun connexion() {
        regle.onNodeWithText("Connecter ma ligne OVH").performClick()
        regle.onNodeWithText("Connecter").assertIsNotEnabled()
        capture("5-connexion")
    }

    @Test @Config(qualifiers = "+night", application = AppliAvecLigne::class) fun renvois() {
        regle.runOnUiThread { androidx.lifecycle.ViewModelProvider(regle.activity)[Vue::class.java].ecran = Ecran.RENVOIS }
        capture("6-renvois")
        regle.onNodeWithText("Je ne réponds pas").performScrollTo().performClick()
        assertEquals(Uri.encode("**61*+33972100000*11*20#"), shadowOf(regle.activity).nextStartedActivity.dataString!!.removePrefix("tel:"))
    }
}
