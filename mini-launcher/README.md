# Mini Launcher

Un écran d'accueil Android épuré (portrait uniquement) : les applis s'ouvrent depuis un alphabet vertical sur les
bords de l'écran, et les dossiers de l'accueil s'ouvrent en cercle.

Pour l'activer : Paramètres > Applis par défaut > Écran d'accueil > **Mini Launcher**
(ou bouton dans les réglages de l'appli).

## Clavier du launcher (18.5)

`Keys.java` : un clavier AZERTY posé sous la recherche et les panneaux à champ de saisie, dans le même
verre que le reste. Ondes qui soulèvent les touches, goutte au-dessus du doigt, accents à l'appui
long, curseur en glissant sur l'espace. Dans la recherche, la touche qui mène à la première appli
brille et celles qui ne mènent à rien s'estompent. C'est une simple vue du launcher, pas un clavier
Android : aucune autorisation, rien d'enregistré. La touche ⌨ rend la main au clavier du téléphone.

18.6 : au milieu, la carte se centre entre le haut de l'écran et le clavier et ne déborde plus.

18.7, côté gamer : les lettres s'envolent jusqu'au champ, étincelles, compteur de combo sur la barre
d'espace (la couleur de l'appli s'ouvre alors en arc-en-ciel), « non » en rouge quand rien ne
correspond, touches aspirées à la fermeture, trois éclairages. Glisser à gauche depuis « effacer »
vide le champ.

18.8, fluidité : contacts cherchés hors du fil d'affichage, cases de la grille gardées d'une lettre à
l'autre, accueil figé derrière le flou pendant la frappe (`Sheet.typing`), effets volants dans un calque
à part, et allègement automatique si le téléphone ne suit pas (`Keys.watch`).

19.0, taille au choix : maintenir la touche ⌨ (ou Réglages > Panneaux > Régler la taille au doigt) puis
étirer les bords ; glisser au milieu déplace le clavier. Largeur 60 à 100 %, hauteur, place, espace entre
les touches et taille des lettres se règlent aussi par curseurs. Largeur d'origine : 92 %.

19.1, écriture en glissant (`Swipe.java`) : tracer un mot sans lever le doigt. Le tracé est comparé, sur le
téléphone, aux noms d'applis, d'outils et de contacts (si permis), puis à 16 000 mots français courants
(`resources/fr/minilauncher/mots.txt`, tirés de pyspellchecker, licence MIT jointe). Les autres mots possibles
s'affichent au-dessus des touches ; ⌫ juste après efface le mot entier. Réglage « Écrire en glissant ».

## Widgets du launcher (18.9)

Appui long dans le vide > Widget : 21 widgets dessinés par le launcher (`Minis.java`, `MiniView.java`,
`MiniData.java`), vrais éléments de la grille (déplacer, étirer, retirer, couleur et fond au choix) :
horloge, heure, date, calendrier, météo, soleil, lune, musique, batterie, luminosité, volume,
interrupteurs, minuteur, chronomètre, tâches, note, compte à rebours, heures du monde, boussole,
stockage, temps qui passe. Ils s'animent quelques secondes au retour sur l'accueil ou au toucher, puis
ne se redessinent que si leur contenu change. Météo : Open-Meteo, sans compte ; seules la ville tapée et
ses coordonnées sont envoyées, la position du téléphone n'est jamais lue. Musique : demande l'accès aux
notifications. Minuteur : la sonnerie est celle de l'appli Horloge.

19.2, 17 widgets de plus (`MiniMore.java`) et une galerie rangée par thème : agenda, prochain réveil, jours
fériés (France), pas du jour, verres d'eau, habitude, respiration, temps d'écran, débit Internet, photo, système
solaire, proverbe, compagnon, dés, pile ou face, morpion, compteur. Autorisations demandées seulement en
touchant le widget : agenda (lecture), activité physique (pas), accès aux données d'utilisation (temps
d'écran). Rien n'est envoyé. La photo est copiée en réduit dans le launcher.

19.3, déplacement sur l'accueil : tirer trop loin vise la case du bord ; un widget ou un dossier étendu pousse
les éléments plus petits vers les cases libres proches, et un message dit ce qui a bougé ou ce qui bloque (utile
pour les dossiers invisibles).

## Fond d'écran en 3D (18.4)

Réglages > Apparence > Fond d'écran en 3D (`Relief.java`, `DepthMap.java`) : le fond suit
l'inclinaison. Au choix, des lumières qui flottent à plusieurs distances devant le fond actuel, et
une photo dont le proche glisse devant le lointain. La profondeur est estimée sur le téléphone
(détachement des bords, netteté, hauteur) et la photo se déforme par un maillage, sans déchirure.
Android interdit aux applis de lire le fond du téléphone : la photo se choisit donc ici.

19.4 : relief plus fort et indépendant de la cadence du capteur ; la photo bouge aussi quelques secondes toute
seule au retour sur l'accueil (réglage « Mouvement ») ; choix de la photo depuis le menu de l'accueil > Fond
d'écran ; lumières plus foncées sur un fond clair.

## Verre vivant partout (18.2)

Les animations de la recherche (`Glass.java`) vont aussi dans les dossiers et bulles, la carte de
l'alphabet, la mosaïque et l'arc : nappes de lumière dans le verre, lumière qui court sur le contour,
ondes, couleur de l'appli visée. Tous les champs de saisie s'ouvrent en capsule et ondulent à la
frappe ; dans les listes filtrées, l'orbite entoure la première trouvée. La barre de recherche de
l'accueil s'anime à chaque retour. Tout se coupe avec « Panneaux vivants ».

## Déplacement et Réglages lumineux (18.1)

Déplacer une icône ou un widget (`DragLight.java`) : la grille s'éclaire autour du doigt, un cadre
lumineux glisse jusqu'à la case visée (rouge si la place est prise), le dossier visé gonfle. Au
lâcher, l'élément glisse dans sa case et une onde bouscule ses voisines.

Réglages (`LiveGlow.java`) : lueur qui dérive, page qui s'ouvre en cercle depuis sa tuile, lumière
autour des cartes à l'arrivée et quand on allume un réglage (coupé avec « Panneaux vivants »).

## Une seule signature visuelle (18.0)

Dossiers, bulles, alphabet, mosaïque, arc et recherche partagent les mêmes effets (`Fx.java`) :
mêmes durées, onde d'ouverture avec étincelles, éclat puis reflet d'inclinaison, traînée du doigt,
halo et orbite de l'appli visée, étiquette du nom, et envol des autres applis au lancement.
La mosaïque prend le verre des dossiers (couleur et opacité réglées pour eux).

Tous les panneaux (`PanelFx.java`) ont la lumière de la recherche, en plus calme : à la couleur de
l'appli dans son menu, du dossier dans le sien, d'accent ailleurs. Les champs de saisie sont tous des
capsules. Le réglage « Recherche vivante » devient « Panneaux vivants ».

## Recherche vivante (17.8)

- **Ouverture :** le champ s'ouvre depuis son centre, l'invite s'écrit lettre par lettre et un reflet
  balaie le panneau, puis suit l'inclinaison du téléphone (réglage « Reflets »).
- **Lumières :** des nappes de couleur dérivent dans le verre et prennent la couleur de l'appli en
  tête des résultats. Deux traits de lumière courent sur le contour du panneau et du champ.
- **Frappe :** chaque lettre lance une onde depuis le curseur et la loupe tressaille.
- **Lancement (grille) :** l'appli choisie grossit, les autres s'envolent.

Réglages > Panneaux et recherche > « Recherche vivante » pour couper ces effets.

## Mosaïque dans la grille, comme un dossier (17.7)

La mosaïque est une case de la grille, comme un dossier ou une bulle :
- **Apparence :** l'apparence du premier dossier, avec toutes les applis en miniature et
  « Mosaïque » dessous.
- **Ouvrir :** un toucher l'ouvre tout de suite. Elle naît de sa case et s'étend à tout l'écran.
- **Maintenir et glisser :** la loupe suit le doigt ; lâcher ouvre l'appli. Au bord de l'écran,
  lâcher annule.
- **Simple toucher sans glisser :** elle reste ouverte. On touche ensuite l'appli voulue ; toucher à
  côté, au bord ou Retour la ferme.
- **Déplacer :** un appui long sans bouger la referme et soulève sa case (menu « Retirer de
  l'accueil »), qu'on déplace comme un dossier.

Le réglage de taille de l'ancienne case flottante disparaît : elle a la taille d'une icône.

## Bulles = vrais éléments de la grille (17.6)

Les bulles Alphabet et Contacts sont désormais des éléments de la grille d'accueil, exactement comme
un dossier :
- **Position fixe :** elles occupent une case, comme une icône ou un dossier.
- **Ouvrir :** le cercle s'ouvre dès le toucher, sous le doigt ; en glissant, on va jusqu'à la lettre
  puis à l'appli, et on lâche.
- **Déplacer :** un appui long sans bouger referme le cercle et soulève la bulle. Le menu
  « Retirer de l'accueil » s'affiche ; en glissant, on la déplace de case en case, comme un dossier.
- **Apparence :** la forme, le fond, l'opacité et le contour du premier dossier, avec le nom dessous.
- **Garde-fous :** aucune appli ne peut être déposée sur une bulle, et une bulle ne crée jamais de
  dossier.

## Mosaïque fermée habillée comme les dossiers (17.4)

La case de la mosaïque reprend l'apparence du premier dossier de l'accueil :
- même forme, ronde ou carrée arrondie ;
- même fond teinté de sa couleur, avec la même opacité de fond ;
- même contour : bord de couleur, ou liseré clair.

Toutes les applis en miniature restent visibles dedans, découpées à la forme du dossier.

## Orbite sur le meilleur résultat de recherche (17.3)

Dans la recherche, l'appli la plus proche de ce qu'on tape (celle qu'Entrée ouvre) reçoit les effets
des dossiers :
- un halo d'accent qui respire derrière l'icône ;
- deux arcs blancs et deux arcs d'accent en orbite autour d'elle ;
- une onde qui jaillit quand une nouvelle appli prend la tête des résultats.

## Mosaïque aux effets des dossiers (17.2)

La mosaïque ouverte reprend tous les effets du cercle des dossiers :
- **Traînée lumineuse :** le doigt laisse une traînée en glissant.
- **Reflets :** un éclat balaie la mosaïque à l'ouverture, puis une bande de reflet suit l'inclinaison
  du téléphone (réglage « Reflets »).
- **Survol :** l'onde et l'anneau en orbite autour de l'appli visée.
- **Lancement :** l'appli lancée grossit et les autres s'envolent autour d'elle pendant que la
  mosaïque s'efface.

## Mosaïque plein écran (17.1)

- **Ouverture :** comme un dossier, la mosaïque naît du point touché et s'étend en cercle, avec un
  front lumineux, jusqu'à occuper tout l'écran. Les icônes surgissent en vague quand le cercle les
  atteint. La grille plein écran est calculée pour avoir les plus grandes cases possibles.
- **Inchangé :** la loupe, la bulle au-dessus du pouce et « lâcher ouvre ».
- **Annuler :** doigt amené au bord de l'écran, le cadre devient rouge et « Lâcher pour annuler »
  s'affiche ; lâcher là ne lance rien.
- **Fermeture :** la mosaïque se referme dans la case, ou sur l'appli lancée.

## Traînée lumineuse sur l'alphabet (17.0)

Le doigt laisse sur l'alphabet des bords la même traînée que dans les dossiers : des points de lumière
dans la couleur d'accent, avec un cœur blanc, qui s'éteignent en 0,38 s. Ils finissent de s'effacer
après le lâcher.

## Sortie de veilleuse plus rapide (16.9)

- La sortie est plus rapide : maintien de 1,2 s, extinction en 0,4 s, accueil revenu en 1,3 s environ.
- La luminosité d'avant la veilleuse est réécrite en forçant le système à l'appliquer (valeur voisine,
  puis la vraie). Avant, HyperOS ignorait la valeur identique et restait sur son propre réglage.

## Widgets Lampe et Veilleuse

Deux tuiles de verre à poser sur l'écran d'accueil (appui long sur le fond → Widgets → Mini Launcher) :
- **Lampe torche** : un toucher allume la lampe à l'intensité mémorisée ou l'éteint. Allumée, la tuile
  devient dorée et rayonne, avec le pourcentage. Elle suit l'état réel de la lampe, même si elle est
  allumée ailleurs (volet rapide).
- **Veilleuse** : un croissant de lune et des étoiles, avec un halo dans la couleur choisie pour la
  veilleuse. Un toucher la lance.

## Effets de saison

- Derrière les icônes, selon le mois : neige en hiver (déc.–fév.), pétales au printemps, lucioles
  l'été, feuilles mortes qui tourbillonnent en automne. On peut aussi en imposer un, ou aucun
  (Réglages > Apparence > « Effets de saison »).
- Le vent suit l'inclinaison du téléphone ; toucher le vide souffle les flocons autour du doigt.
- La neige tient : les flocons se posent sur le haut des icônes (la couche grossit peu à peu) et
  forment une congère en bas de l'écran. Toucher une icône fait tomber sa neige ; secouer le
  téléphone fait tout dégringoler.

## Ciel vivant

- Réglages > Apparence > « Ciel vivant » (désactivé par défaut) : le fond d'écran est remplacé par
  un ciel qui suit l'heure réelle. Aube rosée, ciel bleu, couchant orangé, nuit bleu nuit.
- Le soleil fait sa course en arc (plus orangé près de l'horizon), la lune en croissant la nuit.
- La nuit, les étoiles scintillent et une étoile filante passe de temps en temps.
- Le ciel glisse légèrement quand on incline le téléphone (relief).

## Encre de l'horloge

- Réglages > Horloge > « Encre » : unie, couleur d'accent, dégradé, aurore animée (les couleurs
  coulent lentement dans les chiffres et la date) ou holographique (les reflets arc-en-ciel glissent
  dans les chiffres quand on incline le téléphone).

## Bords lumineux

- Une notification arrive pendant que l'accueil est affiché : deux traînées de lumière de la
  couleur de l'appli partent du haut, font le tour de l'écran par ses coins arrondis et se
  rejoignent en bas, puis tout le contour luit et s'éteint.
- En déverrouillant sur l'accueil, la même lumière fait le tour, aux couleurs de l'accent.
- Réglages > Apparence : « Bords lumineux » et « Lumière au déverrouillage ».

## Halo, veille, musique, goutte

- Halo des notifications : tant qu'une appli a une notification, un halo de sa couleur dominante
  pulse doucement autour de son icône.
- Veille nocturne : de 22 h à 6 h (transition d'une heure), l'accueil s'assombrit doucement et les
  icônes respirent lentement.
- Aurore au rythme de la musique (optionnel, coupé par défaut) : l'aurore pulse sur les basses de
  la musique jouée par le téléphone. Android demande l'accès à l'audio ; rien n'est enregistré.
- Dossiers en goutte liquide : à l'ouverture, l'icône fond en goutte qui s'étale en tremblant
  jusqu'au cercle.
- Chacun se règle dans Réglages > Apparence.

## Thèmes

- Sept thèmes complets : Classique, Verre, Néon, Papier, Nuit polaire, Aurore boréale, Coucher de
  soleil. Un seul choix règle la couleur d'accent, les reflets, l'encre et le style de l'horloge,
  le ciel, l'aurore, les effets de saison, le relief, les cercles, l'alphabet et les panneaux.
- Dans Réglages > Apparence (cartes d'aperçu) ou depuis le menu de l'accueil (tuile « Thème ») :
  l'accueil se met à jour avec une onde et un éclat. Chaque réglage reste modifiable ensuite.

## Alphabet en verre vivant

- La bande de l'alphabet devient du verre (dégradé, liseré lumineux) et reçoit la même lumière que
  l'accueil : reflet qui suit l'inclinaison, éclat au retour, anneau au toucher.
- La lettre survolée est sous une goutte d'eau teintée d'accent (bord lumineux, reflet, lumière au
  fond) qui gonfle et tremble en arrivant sur chaque nouvelle lettre.

## Gravité

- Ouvrir une appli de l'accueil : les icônes voisines sont aspirées vers elle.
- Au retour, la vague part de l'appli qu'on quitte : les voisines sont repoussées puis reviennent
  à leur place, les plus proches d'abord, et l'onde de choc part du même endroit.

## Modules coordonnés

- La bulle alphabet, la bulle contacts, la mosaïque et la barre de recherche vivent comme les
  icônes : même reflet qui suit l'inclinaison (brillant ou holographique), même éclat au retour,
  même anneau de lumière au toucher, même relief 3D, rebond en gelée à la secousse (l'horloge
  aussi), et la neige s'y pose ; toucher le module fait tomber sa neige.

## Relief 3D et secousse

- Icônes en relief 3D : quand on incline le téléphone, chaque icône pivote un peu sur elle-même,
  comme une tuile posée sur l'écran (les widgets pivotent moins), puis revient à plat au repos.
- Secouer le téléphone sur l'accueil : les icônes sautent et rebondissent en gelée, en cascade,
  avec un éclat de lumière et une vibration.
- Les deux se règlent dans Réglages > Apparence.

## Reflets

- Les icônes, noms et widgets reçoivent un reflet qui glisse quand on incline le téléphone (il naît
  avec le mouvement et s'éteint quand on ne bouge plus). Brillant ou holographique (arc-en-ciel),
  ou aucun : Réglages > Apparence > « Reflets sur les icônes ».
- Au retour sur l'accueil, un éclat de lumière balaie les icônes en diagonale.
- Toucher le vide : un anneau de lumière part du doigt et allume les icônes qu'il traverse.
- Les cercles des dossiers aussi : un éclat les balaie à l'ouverture, et le reflet suit
  l'inclinaison du téléphone tant que le cercle est ouvert (même réglage).

## Animation de charge

- En branchant le chargeur, un liquide lumineux monte du bas de l'accueil jusqu'au niveau de la
  batterie (vagues, bulles, pourcentage qui compte), puis redescend. Rouge-orangé sous 20 %, ambre
  sous 50 %, vert au-delà. Branché écran éteint ou dans une appli : elle joue au retour sur
  l'accueil (dans la minute). Réglable dans l'apparence (« Animation de charge »).

## Accessoires

- **Lampe torche réglable** (Android 13+, si le téléphone le permet) : une molette qu'on fait
  tourner (deux tours pour aller de 0 à 100 %, donc un réglage fin), un cran par %, et « − » / « + »
  pour ajuster à l'unité (maintenir : en continu). Bouton d'allumage au milieu. L'action
  « Lampe torche » allume à la dernière intensité et montre le réglage quelques secondes ; allumée,
  elle s'éteint directement. Aussi dans le menu de l'accueil (tuile « Lampe »).

- **Mètre** : règle à l'échelle réelle de l'écran (centimètres à gauche, pouces à droite). On
  fait glisser les deux lignes pour mesurer l'écart, avec un petit cran au millimètre et un plus net
  au centimètre. Si la mesure n'est pas juste : « Calibrer avec une carte » (carte bancaire, côté long).
- **Niveau à bulle** : à plat, bulle ronde sur deux axes ; sur la tranche, un horizon qui reste
  vraiment horizontal et un tube à bulle, avec l'écart en degrés. Vert et vibration quand c'est
  d'aplomb. « Zéro ici » pour régler le zéro, appui long pour revenir au réglage d'usine.
- Dans le menu de l'accueil, les réglages (Accessoires) et comme actions de geste.
- Niveau : toucher l'écran fige la mesure (pour la lire après, quand l'écran n'était pas visible).
- Recherche d'applis : taper « mètre », « niveau », « veilleuse », « lampe »… propose l'outil en pastille.

## Alphabet sur les bords

- Poser le doigt sur un bord et le glisser de haut en bas : la lettre sous le doigt
  grossit (effet loupe) et ses applis apparaissent à côté, en direct.
- Glisser vers l'intérieur jusqu'à l'appli et lâcher. Lâcher sur l'alphabet laisse les
  applis affichées pour un toucher.
- En haut ★ les favoris (épinglés + plus utilisés).
- Appui long sur une appli (accueil ou alphabet) : son menu s'ouvre tout de suite —
  raccourcis de l'appli (« Nouveau message »…), favori, retirer, infos, désinstaller. Glisser
  sans lever le doigt ferme le menu et part en glisser-déposer sur l'accueil.
  « Applis liées » : un mini-dossier propre à chaque appli (ex. le répondeur sous
  Téléphone), rempli avec « + », chaque appli s'ouvre d'un toucher. Sur l'accueil, appuyer
  sur l'appli et glisser ouvre ses applis liées comme un dossier (cercle, colonne, grille ou
  liste : case « Format » du menu) ; lâcher sur l'appli voulue.
- « Modifier l'accueil » (menu de l'accueil) : tout frétille ; poser le doigt sur un élément
  le déplace aussitôt, le « − » d'une appli ou d'un widget le retire ; toucher le vide finit.
- Menu de l'accueil : verrouiller la disposition (plus rien ne bouge), verrouiller l'écran.

## Bulle contacts

Une bulle sur l'accueil (module). Appuyer : les contacts favoris (étoile dans l'appli
Contacts) s'ouvrent en cercle, avec leur photo. Rester un instant sur un contact (ou lâcher
dessus) : ses actions s'ouvrent autour de lui — Appeler (le composeur, l'appel ne part pas
tout seul), SMS, WhatsApp ; glisser sur l'action et lâcher. Maintenir la bulle sans bouger :
la déplacer. Autorisation « Contacts » demandée au premier usage.

## Arc du pouce

Dans le coin bas de l'écran (à droite ou à gauche, module). Appuyer : deux arcs se déploient
depuis le coin. À l'intérieur, les 6 applis les plus utilisées (glisser, lâcher). À
l'extérieur, une molette avec toutes les applis : le pouce la fait tourner (petite vibration
à chaque cran, lettre en cours affichée) ; lâcher ne lance rien, l'arc reste ouvert : on
reprend la molette autant de fois qu'il faut, ou on la lance d'une pichenette (élan, puis
calage). Toucher une appli de la molette l'ouvre ; toucher loin des arcs, ou le coin, referme.
La molette reprend là où on l'avait laissée.

## Mosaïque

Une case sous le pouce (module, Réglages > Modules) qui contient toutes les applis en
miniature, toujours dans le même ordre (alphabétique). Appuyer et maintenir : elle s'agrandit
depuis le doigt (l'endroit touché reste sous le doigt), une loupe grossit et écarte les
applis autour du doigt, une bulle au-dessus du pouce montre l'appli visée et son nom ; lâcher
l'ouvre, lâcher ailleurs referme. Glisser la case tout de suite, sans attendre : la déplacer ;
deux doigts dessus : la déplacer et la redimensionner. Taille et force du zoom réglables. La
case et la bulle alphabet s'effacent quand un dossier ou l'alphabet s'ouvre.

## Bulle alphabet

Une bulle sur l'accueil (module, Réglages > Modules). Appuyer dessus : les lettres s'ouvrent
en cercle autour d'elle, comme un dossier ; glisser sur une lettre : ses applis s'ouvrent
autour de la lettre (les plus utilisées au plus près), comme un sous-dossier ; glisser
jusqu'à l'appli et lâcher. Revenir aux lettres : glisser sur une autre lettre en fond, ou
revenir au centre. Maintenir la bulle sans bouger : la déplacer.

## Accueil

- Horloge (toucher = appli Horloge, ou l'appli choisie) puis une grille d'applis, de dossiers et de widgets.
- **Appui long sur une zone vide** : ajouter une appli, créer un dossier, ajouter un widget,
  fond d'écran, réglages.
- **Applis** : toucher = ouvrir ; appui long puis glisser = déplacer ; appui long sans
  bouger = menu. Lâcher une appli sur une autre crée un dossier ; sur un dossier, elle y entre.
- **Dossiers** : poser le doigt ouvre le dossier en cercle autour de lui ; glisser jusqu'à
  l'appli et lâcher. Un simple toucher garde le cercle ouvert. Maintenir sans bouger :
  déplacer le dossier, ou son menu (applis, renommer, retirer, supprimer).
- **Poser une appli depuis l'alphabet** : à côté de l'alphabet, garder le doigt sur une appli
  (vibration), elle suit le doigt ; la lâcher sur l'accueil, un dossier ou une appli.
- **Depuis la recherche** : maintenir une appli ferme la recherche ; l'icône flotte, poser le
  doigt à l'endroit voulu (glisser si besoin) puis lâcher la pose sur l'accueil.
- **Sortir une appli d'un dossier** : dans le cercle, garder le doigt sur une appli (vibration),
  elle suit le doigt ; lâcher sur une case vide (posée sur l'accueil), sur un autre dossier
  (elle y passe) ou sur une appli (nouveau dossier). Lâcher sans bouger : son menu.
- **Widgets** : reçoivent les touchers ; appui long = déplacer, taille, régler, retirer.
- **Glisser vers le bas** au milieu : à gauche les notifications, à droite le centre de
  contrôle. Sur HyperOS, le centre de contrôle s'ouvre parfois à moitié par l'appel direct :
  les réglages proposent plusieurs méthodes (relance, fermer puis ouvrir, notifications puis
  centre de contrôle, ou désactivé) avec un bouton « Essayer ».

## Aller vite sans chercher

- **Modules** (réglages, première tuile) : lettres dessinées, lettres qui apprennent,
  alphabet sur les bords, pastilles, garder actif — chacun activable. Sans lettres dessinées,
  les glissés partent tout de suite. Appui long dans le vide : menu de l'accueil.
- **Lettres qui apprennent** : lâcher le doigt sur une lettre de l'alphabet ouvre l'appli la
  plus utilisée de cette lettre (entourée dans la liste).
- **Appli d'avant** (par défaut : glisser vers la droite) : rouvre l'avant-dernière appli,
  comme Alt+Tab.
- **Lettres dessinées** : dessiner un tracé dans le vide ouvre l'appli associée ; un tracé
  inconnu demande à quelle appli l'associer. Les lignes droites restent des gestes (ils se
  déclenchent au lever du doigt).

## Pastilles de notification

Sur les applis et dossiers de l'accueil, dans le cercle des dossiers et dans l'alphabet. Il
faut l'« Accès aux notifications » (Réglages > Pastilles) : il sert seulement à compter.
Attention : Google Play Protect bloque l'installation hors Play Store d'une appli qui
déclare cet accès ; couper l'analyse Play Protect le temps d'installer chaque version.

## Veilleuse

Lumière douce pour les enfants : un halo au centre qui se fond dans le noir vers les bords,
écran toujours allumé (menu de l'accueil, geste, ou Réglages > Accueil). Rien ne s'affiche :
glisser ↕ intensité, ↔ couleur, pincer/écarter minuterie (confirmée par vibrations, extinction
en fondu), tourner deux doigts vers la droite : effet bougie (vers la gauche : l'enlever).
Maintenir le doigt 1 s pour quitter (extinction vers le noir, sans éblouissement) ;
épinglage de l'écran en option.

## Gestes

Accueil à portée de pouce (action de geste) : toute la grille descend vers le bas de
l'écran pour atteindre les icônes du haut d'une main ; elle remonte au prochain toucher dans
le vide, au lancement d'une appli, ou en refaisant le geste.

Deux doigts glissés ensemble vers le haut ou le bas sur l'accueil : luminosité du téléphone
(jauge discrète à droite ; droit « Modifier les paramètres système »).

« Entourer pour chercher », refait par Mini Launcher : la tuile des réglages rapides (ou un
geste) capture l'écran (accord d'Android à chaque fois), on entoure du doigt, la zone part
dans Google Lens.

Réglables dans les réglages : double tap dans le vide (par défaut : verrouiller), glisser
vers le haut (par défaut : applis récentes), vers le bas à gauche (notifications) et à droite (centre de contrôle), vers
la gauche, vers la droite. Actions : rien, verrouiller, notifications, centre de contrôle,
ouvrir une appli, lampe torche, appareil photo, recherche web, réglages, applis récentes,
recherche d'applis, musique (lecture/pause, suivant, précédent), volume, son → vibreur →
silencieux, Ne pas déranger, rotation auto, luminosité auto (droit « Modifier les paramètres
système » ; silencieux et Ne pas déranger : « Accès Ne pas déranger »), et panneaux Wi-Fi /
Internet, NFC, Bluetooth, mode avion, économie de batterie (Android ne laisse pas une appli
les basculer elle-même).

Recherche d'applis (par défaut : glisser vers la gauche) : clavier déjà sorti, résultats à
chaque lettre (début du nom, début d'un mot, initiales « gm » → Google Maps, puis contenu ;
les plus utilisées d'abord), Entrée ouvre la première ; sinon, recherche sur le web.

Applis récentes : glisser vers le haut les ouvre en roue autour du doigt ; continuer jusqu'à
l'appli et lâcher (un toucher garde la roue ouverte). Avec l'« Accès aux données
d'utilisation » (autorisation Android, pas l'accessibilité), toutes les applis utilisées ;
sans, celles ouvertes depuis le launcher.

Le verrouillage utilise le droit « administrateur de l'appareil » limité au verrouillage
(demandé au premier usage). Pour désinstaller l'appli : d'abord « Retirer le droit de
verrouillage » dans les réglages.

## Réglages

Appui long sur une zone vide > Réglages du launcher (ou « Mini Launcher » dans le tiroir).
L'écran principal est une grille de tuiles ; chaque tuile ouvre sa page :

- Alphabet : côté(s), hauteur, position, effet loupe, couleur et opacité de la zone,
  couleur des lettres, toujours visible, largeur de la zone tactile.
- Lisibilité : icônes de la barre d'état et texte de l'accueil (horloge, noms) automatiques
  selon la clarté du fond d'écran, ou forcés clair/foncé ; voile sombre en haut.
- Animations : cercles qui s'ouvrent en tourbillon avec un ressort, anneau qui se dessine,
  onde depuis le centre, effet loupe sous le doigt (comme un dock), fermeture en repli ;
  retour sur l'accueil en vague ; applis de l'alphabet qui glissent depuis le bord ; bulle
  qui rebondit au toucher ; lancement en éclat (l'appli grossit, les autres s'envolent) ;
  étincelles dans l'onde ; panneaux qui arrivent avec un ressort ; effet de profondeur (les
  icônes flottent quand on incline le téléphone, réglable) ; panneaux qui repartent vers
  leur bord ; icônes voisines qui s'écartent du doigt dans les cercles ; élément déplacé qui
  penche dans le sens du mouvement ; onde depuis l'icône au lancement.
  Profondeur de champ : un cercle ouvert fait reculer et flouter l'accueil (Android 12+,
  réglable) ; minutes de l'horloge qui tombent en place ; étiquette survolée qui rebondit ;
  bulle de lettre de l'alphabet qui suit le doigt avec un ressort.
  Profondeur de champ aussi avec l'alphabet des bords ; anneau en orbite autour de l'appli
  survolée ; icône qui frétille à l'arrivée d'une notification ; tracé lumineux des gestes.
  Le dossier se déplie (son icône s'efface quand le cercle sort, revient à la fermeture) ;
  icône soulevée pendant l'appui long ; résultats de recherche en cascade.
  Aimant sur l'appli survolée ; vague dans l'alphabet au premier contact ; applis de
  l'alphabet qui repartent vers le bord ; bulle alphabet qui réapparaît en rebondissant.
  Reflet qui tourne sur l'anneau ; appli déposée qui s'engouffre dans le dossier (qui
  l'avale) ; appli ouverte depuis la recherche qui s'agrandit depuis son icône.
  Anneau qui se remplit sous le doigt avant le menu de l'accueil ; icônes qui flottent dans un
  cercle resté ouvert ; récentes plus petites et pâles avec l'âge ; horloge qui rebondit.
  Travelling vers les sous-dossiers ; carte de l'alphabet qui sort de la lettre ; tuiles des
  menus qui éclosent une à une.
  Icône qui bondit au lancement ; globe de la bulle qui tourne ; date qui suit l'heure au
  retour ; veilleuse qui s'allume et s'éteint en fondu ; onde qui jaillit de l'icône survolée ;
  « Aucune appli » qui secoue la tête ; bulle qui rebondit quand on la pose.
  Panneaux à tirer vers leur bord pour les fermer (élastique, retour avec ressort) ;
  vibration de confirmation au lancement d'une appli (Android 11+).
- Pichenette dans les cercles : un geste rapide parti du centre vers une appli l'ouvre, même
  si le doigt se lève avant de l'atteindre.
- Applis nouvelles (installées depuis moins de 3 jours, jamais ouvertes d'ici) : petite
  étincelle dorée sur l'icône, qui scintille dans les cercles et l'alphabet.
- Raccourcis en cercle : pendant un glissé, rester un instant sur une appli ouvre ses
  raccourcis autour d'elle (nouveau message, itinéraire, contact…) ; glisser dessus et
  lâcher. Retour comme pour les sous-dossiers. Réglable (Favoris et dossiers).
  « Animations : aucune » coupe tout.
- Fluidité : l'accueil demande le mode d'affichage le plus rapide (120 Hz si l'écran le
  permet) ; dégradés gardés en mémoire au lieu d'être recréés à chaque image ; animations qui
  partent vite et se posent en douceur ; ombre portée sous les icônes des cercles.
  Anneau teinté de la couleur du dossier ; noms sur une pastille sombre, lisibles sur tout
  fond ; zones de toucher plus généreuses ; pastille centrale en relief.
- Annuler : après chaque changement de l'accueil ou des dossiers (déplacer, retirer,
  supprimer, ranger…), une pastille « Annuler » pendant 5 s remet tout comme avant.
- Dans chaque dossier, un petit point d'accent marque la dernière appli ouverte depuis lui.
- « Disposer les modules » (menu de l'accueil) : chaque module (bulles, mosaïque, arc) montre
  son nom et se déplace d'un doigt ; toucher l'arc le change de coin ; toucher le vide finit.
- Mosaïque agrandie : la lettre de chaque groupe est marquée au coin de sa première appli.
- Aurore : lueurs colorées (accent et teintes voisines) qui ondulent lentement derrière les
  icônes, intensité réglable. Onde de choc : un cercle qui s'ouvre fait onduler l'accueil
  derrière, avec un léger prisme (shader graphique, Android 13+). Traînée d'étincelles sous
  le doigt dans les cercles.
  L'aurore s'allume là où on touche le vide, et devient plus discrète et plus chaude la nuit
  (22 h – 6 h). Onde d'arrivée depuis le bas au retour sur l'accueil. Icônes « gelée » qui
  s'écrasent sous le doigt et rebondissent.
- Dossiers : « Ordre des applis » (Personnaliser) choisi à la main, ou automatique — les plus
  utilisées d'abord, au plus près du doigt.
- Effet de profondeur : le fond d'écran glisse aussi, à l'opposé des icônes (si le fond est
  plus grand que l'écran).
- Morphing : à l'ouverture d'un dossier de l'accueil (icône en grille), ses 4 premières
  applis partent de leur place miniature dans l'icône et grandissent jusqu'au cercle ;
  à la fermeture (sans lancer d'appli), elles y rentrent.
- Alphabet des bords, mosaïque, arc du pouce : mêmes effets que les cercles sous le doigt
  (onde de survol, anneau en orbite ; aimant dans l'alphabet).
- Vibrations fines (Android 11+, si le moteur du téléphone le permet) : micro-tic au survol,
  montée à l'ouverture d'un cercle, clic net au lancement, choc sourd à l'appui long.
- Barre de recherche (module) : pilule de verre en bas de l'accueil ; toucher = recherche
  d'applis au clavier, appui long = recherche vocale, glisser vers le haut = roue des
  applis récentes (le doigt continue dedans), glisser sur le côté = appli d'avant.
- Icônes de dossier sur l'accueil teintées de la couleur du dossier, comme leurs cercles.
- Finitions : flou du fond derrière les panneaux (Android 12+, réglable), lignes qui
  apparaissent en cascade, dossiers avec rebond léger, survol progressif, liseré façon verre,
  assombrissement en halo, icône qui se resserre sous le doigt.
  Alphabet : carte en verre derrière les applis de la lettre, survol progressif, halos.
  Widgets : coins arrondis, marge et fond en verre communs (Réglages > Accueil > Widgets).
  Recherche : champ arrondi avec loupe et croix, lettres trouvées en couleur d'accent,
  premier résultat encadré (« ↵ »), section « Récentes », résultats en fondu.
  Contacts (autorisation facultative) : sous les applis, avec « Appeler », « SMS » et « WhatsApp » ;
  toucher le nom ouvre la fiche.
  Réglages : tuiles colorées, lueur en haut de page, cartes à liseré, interrupteurs en
  pilule, valeurs en pastilles, transitions entre les pages.
- Icônes (Réglages > Apparence) : forme commune (rond, carré arrondi, goutte…), noir et blanc
  ou teintées, packs d'icônes (format ADW / Nova). Éteint par défaut.
- Couleur d'accent automatique (suit le fond d'écran, Android 12+), ambiances en un toucher,
  réglages en thème clair ou sombre.
- Noms des applis : police, taille, une ou deux lignes. Fond d'écran : assombrissement, voile
  dégradé en bas. Ouverture des applis : agrandissement ou révélation depuis l'icône.
- Menus : pictogrammes dessinés et une couleur par action. Pastilles : contour et petit saut
  à l'arrivée d'une notification. Cadre de redimensionnement et repères de grille soignés.
- Horloge : afficher, style (classique, fine, grasse, empilée, date en tête, carte,
  numérique, une ligne), appli ouverte au toucher, taille, position, date.
- Grille : colonnes, lignes, taille des icônes, noms, opacité des icônes et des widgets.
- Favoris : nombre, complément automatique.
- Dossiers : fond et opacité du cercle, taille des icônes et du cercle, noms des applis,
  bordure et fond de l'icône. Pour un dossier précis : maintenir puis lâcher sur place >
  Personnaliser (couleur, style d'icône — grille, première appli, initiale, invisible —, forme).
  Taille sur l'accueil : tuile Taille, puis étirer les poignées du cadre (bord droit, bas,
  coin) ; un grand dossier montre la grille de ses applis. Taille des icônes dans le
  dossier : de très petites à très grandes. Même cadre pour les widgets.
  « Toucher le dossier » : ouvre le cercle, ou icônes directes (toucher une mini-icône ouvre
  son appli ; ailleurs ou « +n », le cercle).
  « Ouverture » : cercle, colonne (glisser vertical, au-dessus ou en dessous du dossier),
  grille de tuiles ou liste (icône + nom). « Afficher le nom » : masque le nom du dossier
  sous l'icône et dans l'ouverture (le nom de l'appli survolée reste affiché).
  Sous-dossiers : tuile « Sous-dossier » du menu d'un dossier, cocher un dossier dans
  « Applis », ou glisser un dossier de l'accueil sur un autre. Dans le cercle, toucher le
  sous-dossier ou rester dessus un instant en glissant l'ouvre ; appui long : son menu, et
  glisser ensuite le sort (case vide de l'accueil ou autre dossier).
  Le dossier parent reste estompé en fond : glisser sur une de ses applis, ou revenir au
  centre du sous-dossier et y rester un instant, ramène au parent dans le même geste.
  Organiser : toucher une appli puis sa nouvelle place ; l'ordre est celui du cercle (en
  haut, puis sens horaire) et les premières sont celles visibles sur l'icône.
  Invisible : la case paraît vide mais reste un dossier (contour en pointillés pendant un
  déplacement).
- Panneaux et recherche : thème (sombre, noir, anthracite, bleu nuit, clair), opacité,
  arrondi ; recherche au milieu (carte flottante), en haut ou en bas, en liste ou en grille
  d'icônes ; une seule appli trouvée = ouverte.
- Effets : couleur d'accent, assombrissement du fond, animations, vibrations.

## Installer

Chaque envoi sur GitHub construit l'APK (action « Mini Launcher (APK) ») et le publie dans
une release `mini-launcher-vN` (fichier `MiniLauncher-<version>.apk`). Les versions suivantes s'installent par-dessus (clé de
signature fixe dans `app/debug.keystore` : clé de test, pas pour le Play Store).

Ensuite, Réglages > Mise à jour cherche la dernière release, la télécharge et la passe à
l'installateur d'Android (autoriser « Installer des applis inconnues » la première fois).

## Code

Java sans dépendance. `HomeActivity`/`HomeView` : le launcher et ses gestes. `HomeGrid` :
la grille. `AlphaStripView` : l'alphabet. `FolderWheelView` : un dossier ouvert en cercle.
`Store` : favoris, dossiers, accueil, réglages. `Menus` : appuis longs. `Sheet` : panneaux
qui montent du bas (listes, choix, saisie). `WidgetPicker` : galerie des widgets. `Shade` : volets.
