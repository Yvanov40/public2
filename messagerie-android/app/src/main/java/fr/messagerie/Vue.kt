package fr.messagerie

import android.app.Application
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Ecran { MESSAGES, CONNEXION, REGLAGES, RENVOIS }

class Vue(app: Application) : AndroidViewModel(app) {
    val reglages = Reglages(app)

    var ecran by mutableStateOf(Ecran.MESSAGES)
    var pret by mutableStateOf(reglages.messagerie() != null); private set
    var demo by mutableStateOf(reglages.demo); private set
    var ligne by mutableStateOf(reglages.ligne); private set
    var messages by mutableStateOf(reglages.messages ?: emptyList()); private set
    var ecoutes by mutableStateOf(reglages.ecoutes); private set
    var releve by mutableStateOf(false); private set
    var occupe by mutableStateOf(false); private set
    var info by mutableStateOf<String?>(null)

    /** Lignes trouvées à la connexion, quand il faut en choisir une */
    var choix by mutableStateOf<List<Ligne>>(emptyList()); private set
    private var clesEnAttente: Cles? = null

    var ouvert by mutableStateOf<Long?>(null); private set
    var charge by mutableStateOf(false); private set
    var lecture by mutableStateOf(false); private set
    var position by mutableFloatStateOf(0f); private set
    var dureeLue by mutableIntStateOf(0); private set
    var hautParleur by mutableStateOf(true); private set
    val textes = mutableStateMapOf<Long, String>()
    private var lecteur: MediaPlayer? = null
    private var suivi: Job? = null
    private var ouverture: Job? = null

    private fun tache(fin: () -> Unit = {}, bloc: suspend () -> Unit) = viewModelScope.launch {
        try {
            bloc()
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            info = "Pas de connexion internet"
        } catch (e: Exception) {
            info = e.message ?: "Une erreur est survenue"
        } finally {
            fin()
        }
    }

    private suspend fun <T> fond(bloc: () -> T): T = withContext(Dispatchers.IO) { bloc() }

    fun actualiser() {
        val m = reglages.messagerie() ?: return
        if (releve) return
        releve = true
        tache({ releve = false }) {
            fond { reglages.relever(m) }
            messages = reglages.messages ?: emptyList()
            if (messages.none { it.id == ouvert }) fermer()
        }
    }

    // --- Connexion ---

    fun lancerDemo() {
        getApplication<Application>().getSharedPreferences("demo", 0).edit().clear().apply()
        reglages.demo = true
        entrer()
    }

    fun connecter(a: String, s: String, u: String) {
        val c = Cles(a.trim(), s.trim(), u.trim())
        occupe = true
        tache({ occupe = false }) {
            val lignes = fond { Ovh(c).lignes() }
            clesEnAttente = c
            when (lignes.size) {
                0 -> info = "Ces clés marchent, mais ton compte OVH n'a pas encore de ligne avec répondeur."
                1 -> garder(lignes[0])
                else -> choix = lignes
            }
        }
    }

    fun choisir(l: Ligne) {
        occupe = true
        tache({ occupe = false }) { garder(l) }
    }

    private suspend fun garder(l: Ligne) {
        val c = clesEnAttente ?: return
        fond {
            reglages.toutEffacer()
            reglages.cles = c
            reglages.ligne = l
        }
        choix = emptyList()
        Releve.programmer(getApplication())
        entrer()
        ecran = Ecran.RENVOIS
        try {
            fond { Ovh(c).toujoursRepondre(l) }
        } catch (e: ErreurOvh) {
            info = "Connecté, mais le répondeur n'a pas pu être activé sur la ligne : active-le dans l'espace client OVH. (${e.message})"
        }
    }

    private fun entrer() {
        demo = reglages.demo
        ligne = reglages.ligne
        pret = true
        messages = emptyList()
        ecoutes = emptySet()
        ecran = Ecran.MESSAGES
        actualiser()
    }

    fun deconnecter() {
        fermer()
        Releve.arreter(getApplication())
        reglages.toutEffacer()
        textes.clear()
        messages = emptyList()
        ligne = null
        demo = false
        pret = false
        ecran = Ecran.MESSAGES
    }

    // --- Écoute ---

    fun ouvrir(m: Message) {
        if (ouvert == m.id) return fermer()
        fermer()
        ouvert = m.id
        reglages.texte(m.id)?.let { textes[m.id] = it }
        charge = true
        ouverture = tache({ if (ouvert == m.id) charge = false }) {
            val f = reglages.fichier(m.id)
            if (!f.exists()) fond { reglages.messagerie()?.audio(m.id, f) }
            if (ouvert == m.id) {
                jouer(f, 0)
                ecoutes = ecoutes + "${m.id}"
                reglages.ecoutes = ecoutes
            }
        }
    }

    private fun jouer(f: File, depuis: Int) {
        lecteur?.release()
        lecteur = null
        val l = MediaPlayer()
        try {
            l.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (hautParleur) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            l.setDataSource(f.path)
            l.prepare()
        } catch (e: Exception) {
            l.release()
            f.delete() // fichier abîmé : il sera retéléchargé
            throw java.io.IOException("Ce message n'a pas pu être lu. Réessaie.")
        }
        l.setOnCompletionListener { lecture = false; position = 0f; it.seekTo(0) }
        l.seekTo(depuis)
        lecteur = l
        dureeLue = l.duration
        reprendre()
    }

    private fun reprendre() {
        lecteur?.start() ?: return
        lecture = true
        suivi?.cancel()
        suivi = viewModelScope.launch {
            while (lecture) {
                lecteur?.let { if (it.duration > 0) position = it.currentPosition / it.duration.toFloat() }
                delay(100)
            }
        }
    }

    fun lirePause() {
        if (lecture) pause() else reprendre()
    }

    fun pause() {
        if (lecture) lecteur?.pause()
        lecture = false
    }

    fun aller(p: Float) {
        position = p
        lecteur?.let { it.seekTo((p * it.duration).toInt()) }
    }

    fun changerSortie() {
        hautParleur = !hautParleur
        val id = ouvert ?: return
        val l = lecteur ?: return
        val etait = lecture
        tache { jouer(reglages.fichier(id), l.currentPosition); if (!etait) pause() }
    }

    fun fermer() {
        ouverture?.cancel()
        lecture = false
        lecteur?.release()
        lecteur = null
        ouvert = null
        charge = false
        position = 0f
        dureeLue = 0
    }

    fun transcrire(m: Message) {
        occupe = true
        tache({ occupe = false }) {
            val t = fond { reglages.messagerie()!!.transcription(m.id) }.ifBlank { "(Aucune parole reconnue)" }
            reglages.texte(m.id, t)
            textes[m.id] = t
        }
    }

    fun supprimer(m: Message) {
        occupe = true
        tache({ occupe = false }) {
            fond { reglages.messagerie()?.supprimer(m.id) }
            if (ouvert == m.id) fermer()
            messages = messages.filter { it.id != m.id }
            reglages.messages = messages
            reglages.oublier(m.id)
            ecoutes = reglages.ecoutes
        }
    }

    // --- Annonce ---

    private var micro: Micro? = null
    private var essai: MediaPlayer? = null
    var enregistre by mutableStateOf(false); private set
    var annonce by mutableStateOf<File?>(null); private set

    fun enregistrer() {
        if (enregistre) {
            val f = File(getApplication<Application>().cacheDir, "annonce.wav")
            enregistre = false
            val m = micro ?: return
            micro = null
            tache { fond { m.arreter(f) }; annonce = f }
        } else {
            annonce = null
            essai?.release()
            essai = null
            tache { micro = Micro().also { it.demarrer() }; enregistre = true }
        }
    }

    fun annonceDepuisTexte(t: String) {
        occupe = true
        annonce = null
        tache({ occupe = false }) {
            val f = File(getApplication<Application>().cacheDir, "annonce.wav")
            fond { lireDansFichier(getApplication(), t, f) }
            annonce = f
        }
    }

    fun ecouterAnnonce() {
        val f = annonce ?: return
        essai?.release()
        tache { essai = MediaPlayer().apply { setDataSource(f.path); prepare(); start() } }
    }

    fun envoyerAnnonce() {
        val f = annonce ?: return
        if (demo) { info = "En démonstration, l'annonce n'est pas envoyée."; return }
        val c = reglages.cles ?: return
        val l = ligne ?: return
        occupe = true
        tache({ occupe = false }) {
            fond { Ovh(c).changerAnnonce(l, f) }
            annonce = null
            info = "Annonce envoyée. OVH peut mettre une minute à l'appliquer."
        }
    }

    override fun onCleared() {
        fermer()
        essai?.release()
        micro?.let { m -> m.arreter(File(getApplication<Application>().cacheDir, "annonce.wav")) }
    }
}
