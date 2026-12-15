# Trame

Un document qui réunit texte, tableaux avec formules, graphiques, images et présentation.
On sélectionne un mot ou un nombre du texte pour en faire une variable, réutilisable dans les formules.

- `trame/index.html` : toute l'appli (une seule page)
- `trame/shell.json` : version de la coque Android et ordinateur ; à augmenter seulement si `trame-android/` ou `trame-desktop/` change
- `trame-android/` : appli Android (la page dans une WebView, fichiers, mise à jour)
- `trame-desktop/` : logiciel Windows, Mac et Linux (Electron)
- `.github/workflows/trame.yml` : compile tout et publie dans la release `trame`

## Installer

Release « trame » du dépôt : `trame.apk` (Android), `Trame-Setup.exe` (Windows),
`Trame-mac-arm64.dmg` (Mac Apple) ou `Trame-mac-x64.dmg` (Mac Intel), `Trame.AppImage` (Linux).

## Mises à jour

À chaque modification poussée, la page est publiée (`trame.html`, `trame-version.json`).
Les applis installées la récupèrent au démarrage : le bouton « Mise à jour disponible » apparaît,
un clic la télécharge et recharge Trame, sans réinstaller. Si `trame/shell.json` augmente,
le bouton propose la nouvelle appli : installation directe sur Android et Windows,
remplacement du fichier sur Linux, image disque à ouvrir sur Mac.

Les documents restent sur l'appareil ; « Fichier » les enregistre en `.trame`.

## PDF formulaire

Dans « Aperçu A4 », « PDF formulaire » exporte un PDF où variables et cellules saisies sont des champs à remplir,
et où calculs et cellules à formule sont des champs calculés. Le moteur de formules (`#pdfrt`, en ES5)
est incorporé au PDF : Acrobat Reader, Firefox, Chrome et Edge recalculent quand on modifie un champ.
Les graphiques restent figés. Sur ordinateur, la page est vectorielle ; sur Android, elle est rendue en image
haute définition sous les champs. `pdf-lib` (MIT) est inclus dans la page (`#pdflib`) et chargé à la demande.

## Schémas

« + Schéma » ajoute une zone libre façon diapositive : formes (rectangle, ellipse, losange, flèche, chevron, étoile, bulle…),
zones de texte, images, traits, flèches et connecteurs accrochés aux formes (droits ou coudés).
On déplace, redimensionne et fait pivoter à la souris ou au doigt, avec magnétisme (grille et repères d'alignement),
sélection multiple, alignement et répartition, premier plan / arrière-plan, copier-coller et Ctrl+D.
Le texte des formes accepte variables et calculs. « ƒ Lier aux données » pilote par formule le remplissage, le contour,
la couleur du texte, la taille, la position, la rotation et l'affichage d'une forme. Coordonnées : largeur 1000 unités.

## Déplacer et disposer les éléments

Chaque titre, paragraphe, liste, tableau, graphique ou schéma est un élément. Au survol, une poignée ⠿ apparaît dans la marge :
un clic sélectionne l'élément, Maj+clic étend la sélection (par exemple un titre et ses paragraphes), « Tout le bloc »
sélectionne le bloc entier. On glisse la poignée pour déplacer la sélection, ou on utilise Alt+Maj+↑/↓.
« Disposition » place la sélection en pleine largeur, à gauche ou à droite (le texte suivant l'entoure, comme dans Word),
ou en bandeau bord à bord. On y règle aussi la largeur, le fond, la couleur du texte et le cadre. Les modèles de schéma
« Bandeau de titre » et « Page libre (A4) » permettent un placement entièrement libre, comme dans PowerPoint.

## Traçabilité

« Tracer » (dans le panneau des noms, sur un calcul ou dans un tableau) montre, comme dans Excel, ce dont une valeur dépend,
ce qu'elle alimente directement, puis par ricochet. On surligne chaque usage et on y saute en un clic.

## Audit civil et fiscal sans tableur

Réglages, Modèles, Exemples, « Audit civil et fiscal » ouvre un audit complet en A4 paysage : généalogie, patrimoine,
masses successorales, capacité d'emprunt, IFI, barèmes, droits du conjoint, succession selon l'ordre des décès,
donation de la nue-propriété et économies. Les données du dossier sont saisies une fois ; tout le reste est calculé.

Fonctions patrimoniales (barèmes 2026) : `DROITS.SUCCESSION(part taxable;"enfant"|"frère"|"neveu"|"tiers"|"conjoint")`,
`DROITS.DONATION`, `USUFRUIT(âge)` et `NUE.PROPRIETE(âge)` (art. 669 CGI), `IFI(base)` avec décote,
`DROITS.AV(capital par bénéficiaire)` (art. 990 I), et `BAREME(montant;seuils;taux)` pour calculer avec un barème
saisi dans un tableau du document.

## Colonnes

On glisse un élément par sa poignée ⠿ sur le bord gauche ou droit d'un autre élément : un trait vertical apparaît et,
au dépôt, les deux se mettent côte à côte (jusqu'à quatre colonnes). On dépose d'autres éléments dans une colonne
comme ailleurs (trait horizontal), on règle les largeurs en glissant le séparateur, et « Sortir des colonnes »
remet la sélection en pleine largeur. Sur la page A4, une rangée de colonnes reste sur une même page.

## Les résultats sont des variables

Un calcul du texte, une cellule de tableau ou un nom du panneau Variables se glisse dans un paragraphe ou dans une
cellule : il y est inséré comme valeur liée, qui suit l'original. S'il n'avait pas de nom, il en reçoit un
automatiquement (tiré des mots qui le précèdent, ou de l'intitulé de la ligne et de la colonne), modifiable ensuite.

## Organiser (téléphone et ordinateur)

Le bouton « Organiser », en tête de la barre d'outils, transforme le document en tuiles : une par titre, paragraphe,
tableau, graphique ou schéma, chacune avec une grosse poignée ⠿. On glisse une tuile par sa poignée pour la déplacer,
sur le bord droit d'une autre tuile pour les mettre côte à côte. Toucher une tuile la choisit ; la barre du bas propose
↑ ↓, « + la suivante », « À côté de celle du dessus », « Sortir des colonnes », Style, Dupliquer, Supprimer et Terminé.
Pendant ce mode, rien n'est modifiable par erreur et le clavier ne s'ouvre pas.

## Diapositives personnalisées

« Présenter » transforme la note en diapositives, sans la ressaisir. Le bouton « Personnaliser » de la barre de présentation règle, en direct :

- le format : 16:9 ou plein écran (en portrait sur téléphone, la diapositive occupe tout l'écran) ;
- où commence une nouvelle diapositive : à chaque titre, à chaque grand titre ou à chaque saut de page ;
- le fond (couleur ou image), la couleur du texte, le titre en bandeau, l'en-tête avec logo, le pied de page et le numéro.

Pour un élément précis : Organiser, touchez-le, puis Style ▾ → « En présentation » : « Masquer » (il reste dans la note et le PDF) ou « Commence une diapo ». Les colonnes et les styles des éléments sont repris dans les diapositives.

Sur téléphone, les boutons de l'en-tête sont regroupés dans le menu ☰ (Mise en page, Aperçu A4, Fichier, Présenter).

## Word, PowerPoint et Excel réunis

- **Formules Excel** : près de 90 fonctions de plus, en français ou en anglais. Finance (VAN, TRI, TRI.PAIEMENTS, VAN.PAIEMENTS, TRI.MODIFIE, CUMUL.INTER, CUMUL.PRINCPER, TAUX.EFFECTIF, TAUX.NOMINAL, PDUREE, AMORLIN, DDB, CAPITAL.RESTANT…), conditions (SI.CONDITIONS, SI.MULTIPLE, SOMME.SI.ENS, NB.SI.ENS, MAX.SI.ENS, OUX, SI.NON.DISPO, CHOISIR…), recherche (RECHERCHEX, INDEX, EQUIV, RECHERCHEH), statistiques, texte et dates (FIN.MOIS, FRACTION.ANNEE, NB.JOURS.OUVRES…). Elles fonctionnent aussi dans le PDF formulaire.
- **Comme Word** : « + Sommaire » (avec numéros de page), titres numérotés (Mise en page), « Note » de bas de page, « Commenter » un passage.
- **Comme PowerPoint** : Style ▾ → « Libre : glisser n'importe où ». L'élément se place à la poignée ✥, se règle en largeur par le bord droit, devant ou derrière le texte, et reste attaché à son paragraphe.
- **Scénarios** (panneau Variables) : plusieurs jeux de valeurs pour les mêmes variables, bascule en un clic, tableau comparatif insérable.
- **Exporter** (Sauvegarde / Fichier) : Word (.docx) et PowerPoint (.pptx) avec valeurs figées ; Excel (.xlsx) avec variables, tableaux et formules traduites ; PDF formulaire, désormais aussi depuis le web, où les variables restent modifiables et le document se recalcule dans Acrobat Reader.

## Diapositives à texte continu

L'habillage de PowerPoint, la fluidité de Word :

- **Mise en page → Format de page → Diapositive 16:9**. L'éditeur montre de vraies diapositives, et le texte coule de l'une à l'autre comme dans Word : on écrit, on insère un tableau au milieu, la suite se décale toute seule. En format A4, l'éditeur montre de même de vraies pages.
- **Habillage** : « Choisir une image de fond » pose une image sous chaque page. Pour reprendre un masque PowerPoint : videz une diapositive du masque, enregistrez-la en PNG, puis choisissez-la ici (une image au format 16:9 bascule la note en diapositives). S'y ajoutent la couleur de fond, le logo centré en haut, l'en-tête, le pied de page et le numéro.
- **Comme PowerPoint, n'importe où** : cliquez dans un espace vide de la page (à côté d'un texte, en bas d'une diapositive…) : « Ajouter ici » propose Texte, Bulle, Tableau, Image, Schéma ou Graphique, posé exactement à cet endroit. Un double-clic dans le vide ouvre directement une zone de texte. Chaque élément se déplace à la poignée ✥, s'élargit par le bord droit, passe devant ou derrière le texte, et suit son paragraphe d'ancrage. Une zone de texte laissée vide disparaît.
- **Manipuler comme dans PowerPoint** : un clic sur un objet (image, graphique, tableau, schéma, encart, bulle) l'entoure d'un cadre. On l'attrape par la barre « ✥ Déplacer » au-dessus ou par n'importe quel bord du cadre ; les images et graphiques s'attrapent directement. Les poignées des coins et des côtés règlent la largeur. Des repères roses magnétiques alignent sur les bords et le milieu de la page et des autres objets (Alt pour les ignorer). Clavier : flèches = 1 mm, Maj + flèches = 5 mm, Suppr, Ctrl+D pour dupliquer, Échap. Un élément du texte qu'on fait glisser devient libre sans bouger à l'écran.
- **Encart** : « + Encart » pose une zone de texte encadrée. Tout nouvel élément de la barre d'outils s'insère à l'endroit du curseur.
- **Variables** : inchangées, dans le texte, les encarts, les schémas et l'en-tête.
- **Sorties** : Présenter affiche les diapositives telles quelles ; l'export PowerPoint crée une diapositive par page, avec le fond, en zones de texte, tableaux et formes modifiables ; l'export Word garde le format et le fond ; le PDF formulaire garde le format et les champs.

L'exemple « Audit civil et fiscal » est livré dans ce format.
