package fr.lecteur

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipDrawable
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator

sealed class Row {
    class Header(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null) : Row()
    class Note(val text: String, val icon: Int = 0) : Row()
    class Chips(
        val items: List<String>, val onClick: (String) -> Unit, val onLong: (String) -> Unit,
        val selected: Set<String> = emptySet()
    ) : Row()
    /** fresh : vidéo d'une chaîne suivie, pas encore regardée (pastille comme les épisodes). */
    class Video(
        val v: Vid, val onClick: () -> Unit, val onLong: () -> Unit, val fresh: Boolean = false,
        /** Balayer la ligne : 1 = vers la droite, -1 = vers la gauche. */
        val onSwipe: ((Int) -> Unit)? = null
    ) : Row()
    class Carousel(val items: List<Vid>, val onClick: (Vid) -> Unit, val onLong: (Vid) -> Unit) : Row()
    class Avatars(
        val items: List<Chan>, val onClick: (Chan) -> Unit, val onLong: (Chan) -> Unit, val lines: Int = 1,
        /** Pastille pleine : du nouveau. */
        val badges: Set<String> = emptySet(),
        /** Pastille plus discrète : pas encore tout écouté / vu. */
        val softBadges: Set<String> = emptySet()
    ) : Row()
    class Channel(
        val c: Chan, val subs: String?, val subscribed: Boolean,
        val onClick: () -> Unit, val onToggle: () -> Unit, val kind: String = "Chaîne"
    ) : Row()
    class ChannelHeader(
        val c: Chan, val subs: String?, val subscribed: Boolean,
        /** Pochette carrée (podcast) plutôt que ronde (chaîne). */
        val square: Boolean = false,
        val onToggle: () -> Unit
    ) : Row()
    class Entry(
        val title: String,
        val subtitle: String?,
        val thumb: String?,
        val icon: Int,
        val onClick: () -> Unit,
        val onLong: (() -> Unit)? = null,
        /** Grisé (épisode déjà écouté). */
        val dim: Boolean = false,
        /** Peut s'afficher en tuile quand la disposition « Cartes » est choisie. */
        val tile: Boolean = false,
        /** Coché en sélection multiple. */
        val selected: Boolean = false,
        /** Avancement de la lecture, 0 à 1 (barre sous la vignette). */
        val progress: Float = 0f,
        /** En cours de lecture : titre dans la couleur de l'appli. */
        val playing: Boolean = false,
        /** Bouton « ⋯ » au bout de la ligne (options). */
        val onMore: (() -> Unit)? = null,
        /** Balayer la ligne : 1 = vers la droite, -1 = vers la gauche. */
        val onSwipe: ((Int) -> Unit)? = null
    ) : Row()
    class Choice(val title: String, val sub: String?, val labels: List<String>, val selected: Int, val onSelect: (Int) -> Unit) : Row()
    class Slider(
        val title: String, val sub: String?, val value: Float, val from: Float, val to: Float, val step: Float,
        val format: (Float) -> String, val onChange: (Float) -> Unit
    ) : Row()
    class Toggle(val title: String, val sub: String?, val checked: Boolean, val onChange: (Boolean) -> Unit) : Row()
    class Colors(val title: String, val items: List<Pair<String, Int>>, val selected: Int, val onSelect: (Int) -> Unit) : Row()
    class Track(
        val title: String, val sub: String?, val thumb: String?, val number: String? = null,
        val playing: Boolean = false, val liked: Boolean = false, val round: Boolean = false,
        val onClick: () -> Unit, val onLong: (() -> Unit)? = null,
        /** En disposition « Cartes », devient une tuile carrée s'il a une image (non pour les listes de liens). */
        val tile: Boolean = true,
        /** Balayer la ligne : 1 = vers la droite (lire ensuite), -1 = vers la gauche (j'aime). */
        val onSwipe: ((Int) -> Unit)? = null
    ) : Row()
    class Card(
        val title: String, val sub: String?, val thumb: String?, val round: Boolean = false, val onClick: () -> Unit,
        val onLong: (() -> Unit)? = null,
        /** Petit bouton ▶ sur la pochette : lire sans ouvrir la page. */
        val onPlay: (() -> Unit)? = null
    )
    class Cards(val items: List<Card>) : Row()
    /** Aperçu en direct du style, de la disposition et des sections (réglages « Apparence »). */
    object Preview : Row()
    /** Grille fixe de tuiles carrées (genres) : toujours en [columns] colonnes, quelle que soit la disposition. */
    class Grid(val items: List<Card>, val columns: Int = 3) : Row()
    class MusicHeader(
        val title: String, val sub: String?, val thumb: String?, val round: Boolean,
        val onPlay: (() -> Unit)?, val onShuffle: (() -> Unit)?, val onMore: (() -> Unit)? = null,
        val saveLabel: String? = null, val saved: Boolean = false, val onSave: (() -> Unit)? = null
    ) : Row()
    /** Grille de petites tuiles (accès rapide, comme Spotify). */
    class QuickItem(val title: String, val thumb: String?, val icon: Int, val onClick: () -> Unit, val onLong: (() -> Unit)? = null)
    class Quick(
        val items: List<QuickItem>, val labels: Pair<String, String>? = null,
        /** Version basse, sans image (raccourcis discrets). */
        val compact: Boolean = false
    ) : Row()
    class Progress(
        val title: String,
        val state: String,
        val pct: Int?,
        val icon: Int,
        val actionIcon: Int,
        val onAction: () -> Unit,
        val onClick: (() -> Unit)? = null
    ) : Row()
}

/** Une liste pour tout : titres, recherches, cartes vidéo, chaînes, fichiers, téléchargements. */
class RowAdapter(
    /** Toujours en lignes (bulle de recherche), quelle que soit la disposition choisie. */
    private val compact: Boolean = false
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<Row> = emptyList()

    companion object {
        /** Grille de 12 : se partage en 1, 2, 3 ou 4 colonnes selon la section. */
        const val SPAN = 12

        /** Nom stable d'une section : sans les compteurs (« Nouveautés · 131 pas vues » → « Nouveautés »). */
        fun sectionKey(text: String): String {
            if (text.startsWith("Résultats pour")) return "Résultats"
            return text.substringBefore(" · ").replace(Regex("\\d+"), "").trim()
        }
    }

    /** Disposition de chaque ligne : 0 = liste, 1 à 4 = cartes sur autant de colonnes. */
    private var lvl = IntArray(0)
    private var scl = FloatArray(0)
    /** Titres de section dont on peut changer l'affichage (vidéos, épisodes, tuiles, albums dessous). */
    private var adjustable = BooleanArray(0)
    private var keys = arrayOfNulls<String>(0)

    /** Maintenir un titre de section : réglage d'affichage de cette section. */
    var onSectionLong: ((anchor: View, key: String, title: String, adjustable: Boolean) -> Unit)? = null

    fun levelAt(p: Int) = lvl.getOrElse(p) { 0 }
    private fun scaleAt(p: Int) = scl.getOrElse(p) { Settings.tileScale }
    /** Au moins une section en plusieurs colonnes : la liste prend une petite marge sur les côtés. */
    fun multiColumn() = lvl.any { it > 1 }

    private fun look(key: String?): Pair<Int, Float> {
        val global = (if (Settings.cards) Settings.columns.coerceIn(1, 4) else 0) to Settings.tileScale
        if (compact) return 0 to Settings.tileScale
        return key?.let { Settings.sectionLook(it) } ?: global
    }

    private fun shapeable(r: Row) = r is Row.Video || r is Row.Cards ||
        (r is Row.Entry && r.tile) || (r is Row.Track && r.tile && r.number == null && r.thumb != null)

    fun rowAt(p: Int): Row? = rows.getOrNull(p)

    /** Action du balayage pour cette ligne (null : la ligne ne se balaie pas). */
    fun swipeAt(p: Int): ((Int) -> Unit)? = when (val r = rows.getOrNull(p)) {
        is Row.Video -> r.onSwipe
        is Row.Entry -> r.onSwipe
        is Row.Track -> r.onSwipe
        else -> null
    }

    fun submit(list: List<Row>) {
        val out = ArrayList<Row>(list.size)
        val lv = ArrayList<Int>(list.size); val sc = ArrayList<Float>(list.size); val ks = ArrayList<String?>(list.size)
        var key: String? = null
        var cur = look(null)
        for (r in list) {
            if (r is Row.Header) { key = sectionKey(r.text); cur = look(key) }
            else if (pageHeader(r)) { key = null; cur = look(null) }
            // Disposition « Liste » : les rangées d'albums / playlists deviennent des lignes
            val items = if (r is Row.Cards && cur.first == 0) r.items.map { c ->
                Row.Track(c.title, c.sub, c.thumb, round = c.round, onClick = c.onClick, onLong = c.onLong)
            } else listOf(r)
            for (x in items) { out += x; lv += cur.first; sc += cur.second; ks += key }
        }
        rows = out
        lvl = lv.toIntArray(); scl = sc.toFloatArray(); keys = ks.toTypedArray()
        adjustable = BooleanArray(rows.size)
        for (i in rows.indices) if (rows[i] is Row.Header && !compact) {
            var j = i + 1
            while (j < rows.size && rows[j] !is Row.Header && !pageHeader(rows[j])) {
                if (shapeable(rows[j])) { adjustable[i] = true; break }
                j++
            }
        }
        recycler?.let { applyPad(it) }
        computeSections()
        notifyDataSetChanged()
    }

    // ——— Sections : un titre et ce qui le suit, dessinées en bloc par [Sections] ———

    private var secStart = IntArray(0)
    private var secEnd = IntArray(0)
    private var secRank = IntArray(0)

    /** Première / dernière ligne de la section encadrée qui contient [p], ou -1 hors section. */
    fun secStart(p: Int) = secStart.getOrElse(p) { -1 }
    fun secEnd(p: Int) = secEnd.getOrElse(p) { -1 }
    /** Rang de la section commençant en [start] (0, 1, 2…) : les blocs voisins alternent de nuance. */
    fun secRank(start: Int) = secRank.getOrElse(start) { 0 }

    private fun pageHeader(r: Row) = r is Row.MusicHeader || r is Row.ChannelHeader

    private fun computeSections() {
        val n = rows.size
        secStart = IntArray(n) { -1 }
        secEnd = IntArray(n) { -1 }
        secRank = IntArray(n)
        if (compact || Settings.blocks == "none") return
        var i = 0
        var rank = 0
        while (i < n) {
            val r = rows[i]
            val headed = r is Row.Header
            // Le contenu juste sous l'en-tête d'un album, d'un artiste ou d'un podcast forme aussi un bloc
            val afterPage = i > 0 && pageHeader(rows[i - 1]) && !pageHeader(r) && !groupable(r)
            if (!headed && !afterPage) { i++; continue }
            var j = i + 1
            while (j < n && rows[j] !is Row.Header && !pageHeader(rows[j]) && !groupable(rows[j])) j++
            if (j - i >= (if (headed) 2 else 1)) {
                for (k in i until j) { secStart[k] = i; secEnd[k] = j - 1 }
                secRank[i] = rank++
            }
            i = j
        }
    }

    private var recycler: RecyclerView? = null
    override fun onAttachedToRecyclerView(rv: RecyclerView) { recycler = rv; applyPad(rv) }
    override fun onDetachedFromRecyclerView(rv: RecyclerView) { if (recycler === rv) recycler = null }

    private fun applyPad(list: RecyclerView) {
        if (list.layoutManager !is androidx.recyclerview.widget.GridLayoutManager) return
        val pad = if (multiColumn()) (7 * list.resources.displayMetrics.density).toInt() else 0
        if (list.paddingLeft != pad) list.setPadding(pad, list.paddingTop, pad, list.paddingBottom)
    }

    /** En disposition « Cartes », épisodes, fichiers et morceaux deviennent des tuiles carrées. */
    private fun isTile(r: Row, p: Int) = levelAt(p) > 0 &&
        ((r is Row.Entry && r.tile) || (r is Row.Track && r.tile && r.number == null && r.thumb != null))

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = if (isTile(rows[position], position)) 19 else when (rows[position]) {
        is Row.Header -> 0
        is Row.Note -> 1
        is Row.Chips -> 2
        is Row.Video -> if (levelAt(position) > 0) 3 else 10
        is Row.Carousel -> 4
        is Row.Avatars -> 5
        is Row.Channel -> 6
        is Row.ChannelHeader -> 7
        is Row.Entry -> 8
        is Row.Progress -> 9
        is Row.Choice -> 11
        is Row.Slider -> 12
        is Row.Toggle -> 13
        is Row.Colors -> 14
        is Row.Track -> 15
        is Row.Cards -> 16
        is Row.MusicHeader -> 17
        is Row.Quick -> 18
        is Row.Grid -> 20
        is Row.Preview -> 21
    }

    /** Nombre de colonnes occupées. En « Cartes » à 1 colonne, la grille en a 2 :
     *  la vidéo prend toute la largeur, les tuiles carrées vont par deux. */
    fun spanSize(position: Int, spanCount: Int): Int {
        val c = levelAt(position)
        if (position !in rows.indices || c == 0) return spanCount
        val r = rows[position]
        return when {
            isTile(r, position) -> spanCount / c.coerceAtLeast(2)
            r is Row.Video -> spanCount / c
            else -> spanCount
        }
    }

    private class H(v: View) : RecyclerView.ViewHolder(v)

    /** Dernière page ouverte (pour n'animer l'en-tête qu'à l'arrivée sur une nouvelle page). */
    private var lastHeader = ""

    private class StripHolder(v: View, val box: LinearLayout) : RecyclerView.ViewHolder(v)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        fun make(layout: Int) = H(inf.inflate(layout, parent, false).also { Ui.applyFont(it); Ui.squareButtons(it) })
        return when (viewType) {
            10 -> make(R.layout.item_video_row)
            19 -> make(R.layout.item_tile)
            11, 12, 13, 14 -> make(R.layout.item_setting)
            0 -> make(R.layout.item_header)
            1 -> make(R.layout.item_note)
            15 -> make(R.layout.item_track)
            18, 20 -> H(LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                val d = resources.displayMetrics.density
                setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
            })
            17 -> make(R.layout.item_music_header)
            2, 4, 5, 16 -> {
                val ctx = parent.context
                val d = ctx.resources.displayMetrics.density
                val box = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
                }
                val scroll = NestedHScroll(ctx).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    isHorizontalScrollBarEnabled = false
                    addView(box)
                }
                StripHolder(scroll, box)
            }
            3 -> make(R.layout.item_video_card)
            6 -> make(R.layout.item_channel)
            7 -> make(R.layout.item_channel_header)
            8 -> make(R.layout.item_entry)
            21 -> H(StylePreview(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            else -> make(R.layout.item_download)
        }
    }

    /** Titre d'épisode : la pastille « non écouté » prend la couleur de l'appli. */
    /** Mots de la recherche en cours, mis en gras dans les titres des résultats. */
    var highlight: String? = null

    private fun fold(c: Char): Char {
        val n = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
        return (n.firstOrNull() ?: c).lowercaseChar()
    }

    /** Le titre avec les mots cherchés en gras (sans tenir compte des accents ni des majuscules). */
    private fun hl(text: String): CharSequence {
        val q = highlight?.trim().orEmpty()
        if (q.isEmpty() || text.isEmpty()) return text
        val folded = String(CharArray(text.length) { fold(text[it]) })
        val words = q.split(Regex("\\s+")).map { w -> String(CharArray(w.length) { fold(w[it]) }) }.filter { it.length >= 2 }
        if (words.isEmpty()) return text
        var out: android.text.SpannableString? = null
        for (w in words) {
            var i = folded.indexOf(w)
            while (i >= 0) {
                if (out == null) out = android.text.SpannableString(text)
                out.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), i, i + w.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i = folded.indexOf(w, i + w.length)
            }
        }
        return out ?: text
    }

    private fun dotted(v: View, text: String): CharSequence {
        if (!text.startsWith("● ")) return text
        return android.text.SpannableString(text).apply {
            setSpan(
                android.text.style.ForegroundColorSpan(MaterialColors.getColor(v, com.google.android.material.R.attr.colorPrimary)),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    /** Barre d'avancement sur une vignette : fraction 0..1 (0 = cachée). */
    private fun setProgress(root: View, fraction: Float) {
        val bar = root.findViewById<LinearProgressIndicator>(R.id.progress) ?: return
        if (fraction <= 0f) { bar.visibility = View.GONE; return }
        bar.visibility = View.VISIBLE
        bar.setIndicatorColor(MaterialColors.getColor(bar, com.google.android.material.R.attr.colorPrimary))
        bar.setProgressCompat((fraction.coerceIn(0.02f, 1f) * 1000).toInt(), false)
    }

    /** Avancement d'une vidéo / d'un épisode d'après la position retenue. */
    private fun progressOf(id: String, durationSec: Long): Float {
        val pos = Store.position(id)
        return when {
            pos < 0 -> 1f
            pos > 0 && durationSec > 0 -> pos / (durationSec * 1000f)
            else -> 0f
        }
    }

    /** Fond coché (sélection multiple) ou fond normal avec effet au toucher. */
    private fun markSelected(v: View, selected: Boolean) {
        if (selected) {
            v.setBackgroundColor(MaterialColors.getColor(v, com.google.android.material.R.attr.colorSecondaryContainer))
        } else {
            val tv = android.util.TypedValue()
            v.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            v.setBackgroundResource(tv.resourceId)
        }
    }

    private fun bindTile(v: View, row: Row, position: Int) {
        val cols = levelAt(position)
        val tileScale = scaleAt(position)
        val title = v.findViewById<TextView>(R.id.title)
        val sub = v.findViewById<TextView>(R.id.sub)
        val img = v.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.thumb)
        val scale = tileScale * when (cols) { 1, 2 -> 1f; 3 -> 0.9f; else -> 0.82f }
        title.textSize = 14f * scale
        sub.textSize = 12f * scale
        title.maxLines = if (cols >= 3) 3 else 2
        var subText: String? = null
        when (row) {
            is Row.Entry -> {
                title.text = if (row.selected) "✓ " + row.title else dotted(v, row.title)
                subText = row.subtitle
                markSelected(v, row.selected)
                setProgress(v, if (row.progress in 0.001f..0.999f) row.progress else 0f)
                shape(img, false, 12f)
                Thumbs.load(img, row.thumb, row.icon)
                title.setTextColor(MaterialColors.getColor(v, if (row.playing) com.google.android.material.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorOnSurface))
                v.alpha = if (row.dim && !row.selected) 0.45f else 1f
                v.findViewById<TextView>(R.id.title).textSize = 15f * tileScale
                sub.textSize = 12f * tileScale
                v.setOnClickListener { row.onClick() }
                val long = row.onLong
                if (long != null) v.setOnLongClickListener { long(); true } else v.setOnLongClickListener(null)
            }
            is Row.Track -> {
                title.text = (if (row.liked) "♥ " else "") + row.title
                subText = row.sub
                shape(img, row.round, 12f)
                Thumbs.load(img, row.thumb, if (row.round) R.drawable.ic_person else R.drawable.ic_music)
                title.setTextColor(
                    MaterialColors.getColor(
                        v, if (row.playing) com.google.android.material.R.attr.colorPrimary
                        else com.google.android.material.R.attr.colorOnSurface
                    )
                )
                v.alpha = 1f
                markSelected(v, false)
                setProgress(v, 0f)
                v.setOnClickListener { row.onClick() }
                val long = row.onLong
                if (long != null) v.setOnLongClickListener { long(); true } else v.setOnLongClickListener(null)
            }
            else -> {}
        }
        sub.text = subText
        sub.visibility = if (subText.isNullOrEmpty()) View.GONE else View.VISIBLE
        title.gravity = if (row is Row.Track && row.round) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
        sub.gravity = title.gravity
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val v = holder.itemView
        val row0 = rows[position]
        if (row0 is Row.MusicHeader || row0 is Row.ChannelHeader) {
            // L'image d'en-tête a pu être décalée par le défilement d'une autre page
            val img = v.findViewById<View>(R.id.thumb) ?: v.findViewById(R.id.avatar)
            img?.apply {
                translationY = 0f; alpha = 1f; scaleX = 1f; scaleY = 1f
            }
            // Nouvelle page (album, artiste, chaîne, podcast) : l'image s'ouvre, le titre monte
            val key = when (row0) { is Row.MusicHeader -> "m:" + row0.title; is Row.ChannelHeader -> "c:" + row0.c.url; else -> "" }
            if (key != lastHeader) {
                lastHeader = key
                if (Settings.moving && img != null) {
                    val dd = v.resources.displayMetrics.density
                    img.alpha = 0f; img.scaleX = 0.82f; img.scaleY = 0.82f
                    img.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340)
                        .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
                    (v.findViewById<View>(R.id.title) ?: v.findViewById(R.id.name))?.let { t ->
                        t.alpha = 0f; t.translationY = 14 * dd
                        t.animate().alpha(1f).translationY(0f).setStartDelay(80).setDuration(300)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
                    }
                }
            }
        }
        if (isTile(row0, position)) {
            bindTile(v, row0, position)
            return
        }
        try {
            curPos = position
            bindRow(holder, v, row0)
            if (row0 is Row.Header) {
                // Titre en tête d'un bloc : moins d'espace au-dessus (le cadre sépare déjà)
                val d = v.resources.displayMetrics.density
                val boxed = secStart(position) == position && Settings.boxed
                v.setPadding(v.paddingLeft, ((if (boxed) 12 else 20) * d).toInt(), v.paddingRight, v.paddingBottom)
                if (boxed && Settings.style == "sharp") v.background = null // le cadre remplace le filet
                // Maintenir le titre : choisir l'affichage de cette section (liste, colonnes, taille)
                val cb = onSectionLong
                val k = keys.getOrNull(position)
                val t = v.findViewById<TextView>(R.id.text)
                if (cb != null && k != null && !compact) {
                    val adj = adjustable.getOrElse(position) { false }
                    v.setOnLongClickListener { cb(t, k, row0.text, adj); true }
                    t.setOnLongClickListener { cb(t, k, row0.text, adj); true }
                } else { v.setOnLongClickListener(null); t.setOnLongClickListener(null); v.isLongClickable = false; t.isLongClickable = false }
            }
        } finally {
            group(v, position)
        }
    }

    /** Réglages et lignes d'action : regroupés en blocs aux coins arrondis (comme les réglages d'Android). */
    private fun groupable(r: Row?) = r is Row.Choice || r is Row.Slider || r is Row.Toggle || r is Row.Colors ||
        (r is Row.Entry && r.thumb == null && !r.tile && r.progress == 0f)

    private fun group(v: View, position: Int) {
        val lp = v.layoutParams as? RecyclerView.LayoutParams ?: return
        val d = v.resources.displayMetrics.density
        val row = rows.getOrNull(position)
        if (!groupable(row)) {
            if (lp.leftMargin != 0 || lp.bottomMargin != 0) {
                lp.setMargins(0, 0, 0, 0); v.layoutParams = lp
            }
            if (row !is Row.Entry && v.background is android.graphics.drawable.RippleDrawable &&
                (v.getTag(R.id.title) == "groupe")) v.background = null
            return
        }
        val first = !groupable(rows.getOrNull(position - 1))
        val last = !groupable(rows.getOrNull(position + 1))
        val big = 22 * d
        val small = 5 * d
        val top = if (first) big else small
        val bottom = if (last) big else small
        val shape = android.graphics.drawable.GradientDrawable().apply {
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            setColor(MaterialColors.getColor(v, com.google.android.material.R.attr.colorSurfaceContainer))
        }
        val sel = (row as? Row.Entry)?.selected == true
        if (sel) shape.setColor(MaterialColors.getColor(v, com.google.android.material.R.attr.colorSecondaryContainer))
        val ripple = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf((MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnSurface) and 0x00FFFFFF) or (0x1F shl 24)),
            shape, shape
        )
        v.background = ripple
        v.setTag(R.id.title, "groupe")
        lp.setMargins((12 * d).toInt(), 0, (12 * d).toInt(), (if (last) 6 else 2).let { (it * d).toInt() })
        v.layoutParams = lp
    }

    /** Position de la ligne en cours de liaison (pour sa disposition). */
    private var curPos = 0

    private fun bindRow(holder: RecyclerView.ViewHolder, v: View, row0: Row) {
        when (val row = row0) {
            is Row.Header -> {
                val t = v.findViewById<TextView>(R.id.text)
                t.text = row.text
                Ui.title(t, if (Settings.style == "soft") 600 else 700)
                // Magazine : grands titres à empattements, un cran plus petits quand le texte est long
                if (Settings.style == "magazine") t.textSize = when {
                    row.text.length <= 18 -> 28f
                    row.text.length <= 24 -> 23f
                    else -> 20f
                }
                // Net : filet fin au-dessus de chaque section ; Magazine : filet épais, comme dans un journal
                val d = v.resources.displayMetrics.density
                v.background = when (Settings.style) {
                    "sharp", "magazine" -> {
                        val line = MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnSurface)
                        val thick = if (Settings.style == "magazine") 2.5f * d else 1f * d
                        val rule = android.graphics.drawable.GradientDrawable().apply {
                            setColor(if (Settings.style == "sharp") (line and 0x00FFFFFF) or (0x40 shl 24) else line)
                        }
                        android.graphics.drawable.LayerDrawable(arrayOf(rule)).apply {
                            setLayerHeight(0, thick.toInt().coerceAtLeast(1))
                            setLayerGravity(0, android.view.Gravity.TOP)
                            setLayerInset(0, (16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), 0)
                        }
                    }
                    else -> null
                }
                val b = v.findViewById<Button>(R.id.action)
                b.visibility = if (row.action != null) View.VISIBLE else View.GONE
                b.text = row.action?.let { "$it  ›" }
                b.setTextColor(MaterialColors.getColor(b, com.google.android.material.R.attr.colorOnSurfaceVariant))
                b.setOnClickListener { row.onAction?.invoke() }
            }
            is Row.Note -> {
                val loading = row.text == "Chargement…" || row.text == "Recherche…"
                v.findViewById<View>(R.id.skeleton).visibility = if (loading) View.VISIBLE else View.GONE
                val text = v.findViewById<TextView>(R.id.text)
                text.text = row.text
                text.visibility = if (loading) View.GONE else View.VISIBLE
                val icon = v.findViewById<ImageView>(R.id.icon)
                icon.visibility = if (row.icon != 0 && !loading) View.VISIBLE else View.GONE
                if (row.icon != 0) icon.setImageResource(row.icon)
            }
            is Row.Chips -> {
                val box = (holder as StripHolder).box
                box.removeAllViews()
                val d = box.resources.displayMetrics.density
                row.items.forEach { s ->
                    box.addView(Chip(box.context).apply {
                        text = s
                        isCheckable = s in row.selected
                        isChecked = s in row.selected
                        Ui.styleChip(this, s in row.selected)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = (8 * d).toInt() }
                        setOnClickListener { row.onClick(s) }
                        setOnLongClickListener { row.onLong(s); true }
                        Ui.applyFont(this)
                    })
                }
            }
            is Row.Carousel -> {
                val box = (holder as StripHolder).box
                box.removeAllViews()
                val inf = LayoutInflater.from(box.context)
                row.items.forEach { item ->
                    val card = inf.inflate(R.layout.item_small_card, box, false)
                    card.findViewById<TextView>(R.id.title).text = item.title
                    card.findViewById<TextView>(R.id.sub).text = item.meta ?: item.uploader
                    Thumbs.load(card.findViewById(R.id.thumb), item.thumb, R.drawable.ic_video)
                    setProgress(card, progressOf(item.url, item.duration))
                    card.setOnClickListener { row.onClick(item) }
                    card.setOnLongClickListener { row.onLong(item); true }
                    Ui.applyFont(card)
                    box.addView(card)
                }
            }
            is Row.Avatars -> {
                val box = (holder as StripHolder).box
                box.removeAllViews()
                val inf = LayoutInflater.from(box.context)
                val lines = row.lines.coerceAtLeast(1)
                // Plusieurs rangées : colonnes de « lines » ronds, qui défilent ensemble de côté
                row.items.chunked(lines).forEach { col ->
                    val parent = if (lines == 1) box else LinearLayout(box.context).apply {
                        orientation = LinearLayout.VERTICAL
                        box.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                    col.forEach { c ->
                        val a = inf.inflate(R.layout.item_avatar, parent, false)
                        a.findViewById<TextView>(R.id.name).text = c.name
                        // Du nouveau : un anneau aux couleurs de l'appli autour du rond (plein si nouveau,
                        // plus discret s'il reste des choses pas vues), à la place d'un point rouge
                        a.findViewById<View>(R.id.badge).visibility = View.GONE
                        val av = a.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.avatar)
                        val fresh = c.url in row.badges
                        val soft = !fresh && c.url in row.softBadges
                        val dd = av.resources.displayMetrics.density
                        if (fresh || soft) {
                            val ring = MaterialColors.getColor(av, com.google.android.material.R.attr.colorPrimary)
                            av.strokeColor = ColorStateList.valueOf(if (fresh) ring else (ring and 0x00FFFFFF) or (0x70 shl 24))
                            av.strokeWidth = (if (fresh) 2.5f else 1.5f) * dd
                            // L'anneau sur le bord, l'image en retrait : un petit jour entre les deux
                            val pad = (4.5f * dd).toInt()
                            av.setContentPadding(pad, pad, pad, pad)
                            av.background = null
                        }
                        Thumbs.load(av, c.avatar, R.drawable.ic_person)
                        if (fresh && Settings.moving) {
                            // L'anneau « respire » une fois à l'affichage
                            av.scaleX = 0.9f; av.scaleY = 0.9f
                            av.animate().scaleX(1f).scaleY(1f).setStartDelay(150).setDuration(420)
                                .setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).start()
                        }
                        a.setOnClickListener { row.onClick(c) }
                        a.setOnLongClickListener { row.onLong(c); true }
                        Ui.applyFont(a)
                        parent.addView(a)
                    }
                }
            }
            is Row.Video -> {
                val scale = scaleAt(curPos)
                val d = v.resources.displayMetrics.density
                val title = v.findViewById<TextView>(R.id.title)
                val sub = v.findViewById<TextView>(R.id.sub)
                if (levelAt(curPos) > 0) {
                    val cols = levelAt(curPos)
                    val f = scale * when (cols) { 1 -> 1f; 2 -> 0.9f; else -> 0.8f }
                    title.textSize = 15f * f
                    sub.textSize = 12.5f * f
                    title.maxLines = if (cols >= 3) 3 else 2
                    val ph = ((if (cols > 1) 5 else 12) * d).toInt()
                    v.setPadding(ph, v.paddingTop, ph, v.paddingBottom)
                } else {
                    val box = v.findViewById<View>(R.id.thumbBox)
                    val w = (150 * scale * d).toInt()
                    box.layoutParams = box.layoutParams.apply { width = w; height = w * 9 / 16 }
                    title.textSize = 14.5f * scale
                    sub.textSize = 12f * scale
                }
                v.findViewById<TextView>(R.id.title).text = if (row.fresh) dotted(v, "● " + row.v.title) else hl(row.v.title)
                v.findViewById<TextView>(R.id.sub).text = (row.v.meta ?: row.v.uploader)?.let { hl(it) }
                val dur = v.findViewById<TextView>(R.id.duration)
                val ds = Yt.formatDuration(row.v.duration)
                dur.text = ds
                dur.visibility = if (ds.isEmpty()) View.GONE else View.VISIBLE
                Thumbs.load(v.findViewById(R.id.thumb), row.v.thumb, R.drawable.ic_video)
                v.findViewById<View>(R.id.rowMore)?.apply {
                    visibility = View.VISIBLE
                    setOnClickListener { row.onLong() }
                }
                setProgress(v, progressOf(row.v.url, row.v.duration))
                v.setOnClickListener { row.onClick() }
                v.setOnLongClickListener { row.onLong(); true }
            }
            is Row.Channel -> {
                v.findViewById<TextView>(R.id.name).text = row.c.name
                v.findViewById<TextView>(R.id.sub).text = listOfNotNull(row.kind, row.subs).joinToString(" · ")
                Thumbs.loadHi(v.findViewById(R.id.avatar), row.c.avatar, R.drawable.ic_person)
                styleSubscribe(v.findViewById(R.id.subscribe), row.subscribed, row.onToggle)
                v.setOnClickListener { row.onClick() }
            }
            is Row.ChannelHeader -> {
                val name = v.findViewById<TextView>(R.id.name)
                name.text = row.c.name
                Ui.title(name, 700)
                shape(v.findViewById(R.id.avatar), !row.square, 20f)
                val sub = v.findViewById<TextView>(R.id.sub)
                sub.text = row.subs
                sub.visibility = if (row.subs == null) View.GONE else View.VISIBLE
                Thumbs.load(v.findViewById(R.id.avatar), row.c.avatar, R.drawable.ic_person)
                styleSubscribe(v.findViewById(R.id.subscribe), row.subscribed, row.onToggle)
            }
            is Row.Entry -> {
                val et = v.findViewById<TextView>(R.id.title)
                et.text = if (row.selected) "✓ " + row.title else dotted(v, row.title)
                et.setTextColor(MaterialColors.getColor(v, if (row.playing) com.google.android.material.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorOnSurface))
                setProgress(v, if (row.progress in 0.001f..0.999f) row.progress else 0f)
                markSelected(v, row.selected)
                val sub = v.findViewById<TextView>(R.id.sub)
                sub.text = row.subtitle
                sub.visibility = if (row.subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
                Thumbs.load(v.findViewById(R.id.thumb), row.thumb, row.icon)
                v.alpha = if (row.dim && !row.selected) 0.45f else 1f
                v.setOnClickListener { row.onClick() }
                val long = row.onLong
                if (long != null) v.setOnLongClickListener { long(); true } else v.setOnLongClickListener(null)
                v.findViewById<View>(R.id.rowMore)?.apply {
                    val m = row.onMore
                    visibility = if (m != null) View.VISIBLE else View.GONE
                    setOnClickListener { m?.invoke() }
                }
            }
            is Row.Choice -> {
                val content = settingBase(v, row.title, row.sub, null)
                val d = v.resources.displayMetrics.density
                val box = LinearLayout(v.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), 0)
                }
                row.labels.forEachIndexed { i, label ->
                    val chip = Chip(v.context)
                    chip.setChipDrawable(
                        ChipDrawable.createFromAttributes(
                            v.context, null, 0, com.google.android.material.R.style.Widget_Material3_Chip_Filter
                        )
                    )
                    chip.text = label
                    chip.isCheckable = true
                    chip.isChecked = i == row.selected
                    Ui.styleChip(chip, i == row.selected)
                    chip.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = (8 * d).toInt() }
                    chip.setOnClickListener { if (i != row.selected) row.onSelect(i) else chip.isChecked = true }
                    Ui.applyFont(chip)
                    box.addView(chip)
                }
                content.addView(NestedHScroll(v.context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(box)
                })
            }
            is Row.Slider -> {
                val valueView = v.findViewById<TextView>(R.id.value)
                val content = settingBase(v, row.title, row.sub, row.format(row.value))
                val d = v.resources.displayMetrics.density
                val slider = com.google.android.material.slider.Slider(v.context).apply {
                    valueFrom = row.from
                    valueTo = row.to
                    stepSize = row.step
                    value = row.value.coerceIn(row.from, row.to)
                    setLabelFormatter { row.format(it) }
                    addOnChangeListener { _, value, _ -> valueView.text = row.format(value) }
                    addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
                        override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {}
                        override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                            row.onChange(slider.value)
                        }
                    })
                }
                slider.setPadding((4 * d).toInt(), 0, (4 * d).toInt(), 0)
                content.addView(slider)
            }
            is Row.Toggle -> {
                settingBase(v, row.title, row.sub, null)
                val t = v.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.toggle)
                t.visibility = View.VISIBLE
                t.setOnCheckedChangeListener(null)
                t.isChecked = row.checked
                t.setOnCheckedChangeListener { _, c -> row.onChange(c) }
                v.setOnClickListener { t.toggle() }
            }
            is Row.Colors -> {
                val content = settingBase(v, row.title, null, row.items.getOrNull(row.selected)?.first)
                val d = v.resources.displayMetrics.density
                val box = LinearLayout(v.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
                }
                val ring = MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnSurface)
                row.items.forEachIndexed { i, (label, color) ->
                    val swatch = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setSize((22 * d).toInt(), (22 * d).toInt())
                        if (color == 0) {
                            gradientType = android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT
                            colors = intArrayOf(
                                0xFFE53935.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
                                0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFFE53935.toInt()
                            )
                        } else setColor(color)
                        if (i == row.selected) setStroke((2 * d).toInt(), ring)
                    }
                    // Bulle avec pastille de couleur (même composant que les autres choix, fiable au toucher)
                    val chip = com.google.android.material.chip.Chip(v.context).apply {
                        setChipDrawable(
                            ChipDrawable.createFromAttributes(
                                v.context, null, 0, com.google.android.material.R.style.Widget_Material3_Chip_Filter
                            )
                        )
                        text = label
                        chipIcon = swatch
                        isChipIconVisible = true
                        chipIconSize = 22 * d
                        isCheckable = true
                        isChecked = i == row.selected
                        Ui.styleChip(this, i == row.selected)
                        chipIconTint = null
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = (8 * d).toInt() }
                        setOnClickListener { row.onSelect(i) }
                        Ui.applyFont(this)
                    }
                    box.addView(chip)
                }
                content.addView(NestedHScroll(v.context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(box)
                })
            }
            is Row.Track -> {
                val title = v.findViewById<TextView>(R.id.title)
                title.text = hl(row.title)
                title.setTextColor(
                    MaterialColors.getColor(
                        v, if (row.playing) com.google.android.material.R.attr.colorPrimary
                        else com.google.android.material.R.attr.colorOnSurface
                    )
                )
                val sub = v.findViewById<TextView>(R.id.sub)
                sub.text = row.sub?.let { hl(it) }
                sub.visibility = if (row.sub.isNullOrEmpty()) View.GONE else View.VISIBLE
                val num = v.findViewById<TextView>(R.id.number)
                num.text = row.number
                num.visibility = if (row.number == null) View.GONE else View.VISIBLE
                v.findViewById<View>(R.id.liked).visibility = if (row.liked) View.VISIBLE else View.GONE
                v.findViewById<View>(R.id.eqBars)?.let { eq -> eq.visibility = if (row.playing) View.VISIBLE else View.GONE; eq.invalidate() }
                title.textSize = 16f * scaleAt(curPos)
                sub.textSize = 12f * scaleAt(curPos)
                v.alpha = 1f
                val img = v.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.thumb)
                shape(img, row.round, 8f)
                Thumbs.load(img, row.thumb, if (row.round) R.drawable.ic_person else R.drawable.ic_music)
                v.setOnClickListener { row.onClick() }
                val long = row.onLong
                if (long != null) v.setOnLongClickListener { long(); true } else v.setOnLongClickListener(null)
            }
            is Row.Cards -> {
                val box = (holder as StripHolder).box
                box.removeAllViews()
                val inf = LayoutInflater.from(box.context)
                row.items.forEach { c ->
                    val card = inf.inflate(R.layout.item_square_card, box, false)
                    card.findViewById<TextView>(R.id.title).text = c.title
                    val sub = card.findViewById<TextView>(R.id.sub)
                    sub.text = c.sub
                    sub.visibility = if (c.sub.isNullOrEmpty()) View.GONE else View.VISIBLE
                    val img = card.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.thumb)
                    shape(img, c.round, 12f)
                    Thumbs.load(img, c.thumb, if (c.round) R.drawable.ic_person else R.drawable.ic_music)
                    card.setOnClickListener { c.onClick() }
                    c.onLong?.let { l -> card.setOnLongClickListener { l(); true } }
                    card.findViewById<View>(R.id.cardPlay)?.apply {
                        val p = c.onPlay
                        visibility = if (p != null && !c.round) View.VISIBLE else View.GONE
                        setOnClickListener { p?.invoke() }
                    }
                    Ui.applyFont(card)
                    box.addView(card)
                }
            }
            is Row.Grid -> {
                val box = v as LinearLayout
                box.removeAllViews()
                val d = box.resources.displayMetrics.density
                val gap = (8 * d).toInt()
                row.items.chunked(row.columns).forEach { line ->
                    val r = LinearLayout(box.context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { bottomMargin = gap }
                    }
                    for (i in 0 until row.columns) {
                        val c = line.getOrNull(i)
                        val img = SquareImage(box.context)
                        img.scaleType = ImageView.ScaleType.CENTER_CROP
                        if (c != null) {
                            shape(img, c.round, 14f)
                            Thumbs.load(img, c.thumb, R.drawable.ic_music)
                            img.contentDescription = c.title
                            img.setOnClickListener { c.onClick() }
                            c.onLong?.let { l -> img.setOnLongClickListener { l(); true } }
                            img.foreground = android.util.TypedValue().let { tv ->
                                box.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                                androidx.core.content.ContextCompat.getDrawable(box.context, tv.resourceId)
                            }
                        } else img.visibility = View.INVISIBLE
                        r.addView(img, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (i > 0) marginStart = gap
                        })
                    }
                    box.addView(r)
                }
            }
            is Row.Quick -> {
                val box = v as LinearLayout
                box.removeAllViews()
                val inf = LayoutInflater.from(box.context)
                val d = box.resources.displayMetrics.density
                row.labels?.let { (l, r) ->
                    // Titres des deux colonnes
                    val head = LinearLayout(box.context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding((4 * d).toInt(), 0, 0, (6 * d).toInt())
                    }
                    listOf(l, r).forEachIndexed { i, txt ->
                        head.addView(TextView(box.context).apply {
                            text = txt
                            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
                            setTextColor(MaterialColors.getColor(box, com.google.android.material.R.attr.colorOnSurfaceVariant))
                            Ui.applyFont(this)
                            Ui.title(this, 600)
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (i == 1) marginStart = (8 * d).toInt()
                        })
                    }
                    box.addView(head)
                }
                row.items.chunked(2).forEach { pair ->
                    val line = LinearLayout(box.context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { bottomMargin = (8 * d).toInt() }
                    }
                    pair.forEachIndexed { i, q ->
                        val tile = inf.inflate(R.layout.item_quick, line, false)
                        (tile.layoutParams as LinearLayout.LayoutParams).apply {
                            if (i == 0) marginEnd = (4 * d).toInt() else marginStart = (4 * d).toInt()
                        }
                        val qt = tile.findViewById<TextView>(R.id.title)
                        qt.text = q.title
                        // Case vide (colonne plus courte que l'autre)
                        tile.visibility = if (q.title.isEmpty()) View.INVISIBLE else View.VISIBLE
                        val qi = tile.findViewById<ImageView>(R.id.thumb)
                        Thumbs.load(qi, q.thumb, q.icon)
                        if (row.compact) {
                            // Raccourci discret : plus bas, petite icône, texte normal
                            tile.layoutParams.height = (44 * d).toInt()
                            qi.layoutParams = qi.layoutParams.apply { width = (44 * d).toInt(); height = (44 * d).toInt() }
                            qi.background = null
                            qt.textSize = 13f
                            qt.maxLines = 1
                        }
                        tile.setOnClickListener { q.onClick() }
                        q.onLong?.let { l -> tile.setOnLongClickListener { l(); true } }
                        Ui.applyFont(tile)
                        Ui.title(qt, if (row.compact) 500 else 600)
                        line.addView(tile)
                    }
                    // Tuile vide pour garder deux colonnes
                    if (pair.size == 1) line.addView(View(box.context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = (4 * d).toInt() })
                    box.addView(line)
                }
            }
            is Row.MusicHeader -> {
                v.findViewById<TextView>(R.id.title).apply { text = row.title; textSize = 26f; Ui.title(this, 700) }
                val sub = v.findViewById<TextView>(R.id.sub)
                sub.text = row.sub
                sub.visibility = if (row.sub.isNullOrEmpty()) View.GONE else View.VISIBLE
                val img = v.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.thumb)
                shape(img, row.round, 16f)
                Thumbs.loadHi(img, row.thumb, if (row.round) R.drawable.ic_person else R.drawable.ic_music)
                val playAll = v.findViewById<View>(R.id.playAll)
                val shuf = v.findViewById<View>(R.id.shuffleAll)
                val more = v.findViewById<View>(R.id.more)
                playAll.visibility = if (row.onPlay != null) View.VISIBLE else View.GONE
                shuf.visibility = if (row.onShuffle != null) View.VISIBLE else View.GONE
                more.visibility = if (row.onMore != null) View.VISIBLE else View.GONE
                playAll.setOnClickListener { row.onPlay?.invoke() }
                shuf.setOnClickListener { row.onShuffle?.invoke() }
                more.setOnClickListener { row.onMore?.invoke() }
                val save = v.findViewById<MaterialButton>(R.id.save)
                save.visibility = if (row.onSave != null) View.VISIBLE else View.GONE
                // Simple cœur (comme Spotify) : plein = enregistré
                save.text = null
                save.contentDescription = row.saveLabel
                save.setIconResource(if (row.saved) R.drawable.ic_heart else R.drawable.ic_heart_outline)
                save.iconTint = ColorStateList.valueOf(
                    MaterialColors.getColor(
                        save, if (row.saved) com.google.android.material.R.attr.colorPrimary
                        else com.google.android.material.R.attr.colorOnSurfaceVariant
                    )
                )
                save.setOnLongClickListener { android.widget.Toast.makeText(save.context, row.saveLabel, android.widget.Toast.LENGTH_SHORT).show(); true }
                save.setOnClickListener { row.onSave?.invoke() }
            }
            is Row.Preview -> (v as? StylePreview)?.invalidate()
            is Row.Progress -> {
                v.findViewById<ImageView>(R.id.kind).setImageResource(row.icon)
                v.findViewById<TextView>(R.id.title).text = row.title
                v.findViewById<TextView>(R.id.state).text = row.state
                val bar = v.findViewById<LinearProgressIndicator>(R.id.progress)
                val pct = row.pct
                if (pct == null) {
                    bar.visibility = View.GONE
                } else {
                    val indeterminate = pct < 0
                    if (bar.isIndeterminate != indeterminate) {
                        bar.visibility = View.INVISIBLE
                        bar.isIndeterminate = indeterminate
                    }
                    if (!indeterminate) bar.setProgressCompat(pct, true)
                    bar.visibility = View.VISIBLE
                }
                val action = v.findViewById<ImageButton>(R.id.action)
                action.setImageResource(row.actionIcon)
                action.setOnClickListener { row.onAction() }
                val click = row.onClick
                if (click != null) v.setOnClickListener { click() } else v.setOnClickListener(null)
            }
        }
    }

    private fun shape(img: com.google.android.material.imageview.ShapeableImageView, round: Boolean, cornerDp: Float) {
        val d = img.resources.displayMetrics.density
        img.shapeAppearanceModel = if (round)
            com.google.android.material.shape.ShapeAppearanceModel.builder()
                .setAllCornerSizes(com.google.android.material.shape.RelativeCornerSize(0.5f)).build()
        else com.google.android.material.shape.ShapeAppearanceModel.builder().setAllCornerSizes(Ui.corner(img.context, cornerDp)).build()
    }

    /** Prépare une ligne de réglage et renvoie la zone où placer le contrôle. */
    private fun settingBase(v: View, title: String, sub: String?, value: String?): ViewGroup {
        val t = v.findViewById<TextView>(R.id.title)
        t.text = title
        t.visibility = if (title.isEmpty()) View.GONE else View.VISIBLE
        val s = v.findViewById<TextView>(R.id.sub)
        s.text = sub
        s.visibility = if (sub == null) View.GONE else View.VISIBLE
        val val_ = v.findViewById<TextView>(R.id.value)
        val_.text = value
        val_.visibility = if (value == null) View.GONE else View.VISIBLE
        v.findViewById<View>(R.id.toggle).visibility = View.GONE
        v.setOnClickListener(null)
        v.isClickable = false
        val content = v.findViewById<ViewGroup>(R.id.content)
        content.removeAllViews()
        return content
    }

    private fun styleSubscribe(b: MaterialButton, subscribed: Boolean, onToggle: () -> Unit) {
        val bg = MaterialColors.getColor(
            b, if (subscribed) com.google.android.material.R.attr.colorSurfaceContainerHighest
            else com.google.android.material.R.attr.colorPrimary
        )
        val fg = MaterialColors.getColor(
            b, if (subscribed) com.google.android.material.R.attr.colorOnSurface
            else com.google.android.material.R.attr.colorOnPrimary
        )
        b.text = if (subscribed) "Abonné" else "S'abonner"
        b.backgroundTintList = ColorStateList.valueOf(bg)
        b.setTextColor(fg)
        b.setOnClickListener {
            // S'abonner : le bouton rebondit dans une gerbe d'étincelles
            if (!subscribed) {
                Fx.burst(b, MaterialColors.getColor(b, com.google.android.material.R.attr.colorPrimary))
                Fx.pop(b, 0.85f)
            }
            onToggle()
        }
    }
}

/** Image carrée : sa hauteur suit sa largeur (tuiles de genre en grille). */
class SquareImage(ctx: android.content.Context) : com.google.android.material.imageview.ShapeableImageView(ctx) {
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
}
