# Trame

Un éditeur de présentations comme PowerPoint, où chaque texte, chaque valeur et chaque cellule de tableau peut devenir une variable.
Les variables, références et formules se recalculent partout dès qu'une valeur change.

- `trame/index.html` : toute l'appli (une seule page)
- `trame/ancien.html` : l'ancienne version (document continu façon Word), gardée en secours et accessible depuis le menu ☰ dans le navigateur
- `trame/shell.json` : version de la coque Android et ordinateur ; à augmenter seulement si `trame-android/` ou `trame-desktop/` change
- `trame-android/` : appli Android (la page dans une WebView, fichiers, mise à jour)
- `trame-desktop/` : logiciel Windows, Mac et Linux (Electron)
- `.github/workflows/trame.yml` : compile tout et publie dans la release `trame`

## Utilisation

- **Diapositives** : les miniatures sont à gauche. On peut ajouter, dupliquer, glisser pour réordonner et supprimer (menu ⋯ ou clic droit). Le format est 16:9.
- **Objets** : texte, formes (rectangle, arrondi, ellipse, triangle, flèche, chevron, bulle, étoile, traits et flèches), tableaux, images, graphiques et schémas tout faits.
  - Les schémas sont composés de formes ordinaires, modifiables comme les autres.
  - Un clic sélectionne l'objet ; on le fait glisser pour le déplacer, on tire ses poignées pour le redimensionner. Les repères roses aimantent l'objet ; Alt les désactive.
  - Maj+clic ou un cadre tracé à la souris sélectionne plusieurs objets.
  - Double-clic sur la diapo : nouvelle zone de texte. Clic dans le vide : menu « Ajouter ici ».
- **Masque** : fond, logo, pied de page et numéro de diapositive, communs à toutes les diapositives. On l'ouvre par « Modifier le masque » ; on peut le masquer sur une diapositive.
- **Variables**
  - Sélectionnez un texte ou un nombre, puis cliquez « 𝑥 Variable » : il devient une variable et le texte est remplacé par une référence (pastille verte).
  - Dans un tableau, cliquez une cellule puis « 𝑥 Nommer ».
  - « = Calcul » insère un résultat de formule, qu'on peut nommer pour en faire une variable.
  - Les cellules acceptent des formules : `=B2*12`, `=revenus/12`, `=SOMME(Tableau1!B2:B5)`.
  - Le panneau Variables liste toutes les variables : on y modifie une valeur ou une formule, et tout se met à jour. On peut aussi renommer : les formules et les références suivent.
- **Formules** : syntaxe française (`;` entre arguments, virgule décimale), environ 140 fonctions (SOMME, SI, RECHERCHEV, VPM, BARÈME…), avec complétion des noms.
- **Zoom** : boutons − / Ajuster / + en bas à droite, Ctrl+molette, ou pincer à deux doigts.
- **Téléphone**
  - « ＋ Insérer » regroupe les ajouts, et la barre de mise en forme est en bas de l'écran.
  - Un premier toucher sélectionne un objet, un second permet d'écrire, avec un zoom automatique sur la zone.
  - Les fenêtres s'ouvrent en bas de l'écran.
- **Apparence** (menu ☰) : couleur de l'appli et des variables (8 teintes), thème clair, sombre ou automatique, taille normale ou grande. Ce réglage est enregistré sur l'appareil. « Recolorer la présentation » applique la teinte aux diapositives.
- **Raccourcis** : Ctrl+Z / Ctrl+Y, Ctrl+C / X / V, Ctrl+D, Suppr, flèches (Maj : ×10), F5 pour présenter, Échap.

## Exports

- **PowerPoint (.pptx)** : un vrai fichier modifiable. Textes, formes, traits, tableaux et images sont natifs ; les graphiques sont exportés en image. Les valeurs sont figées au moment de l'export.
- **PDF à variables modifiables** : chaque diapositive est une page. Les variables saisies et les cellules à saisir deviennent des champs ; les calculs deviennent des champs calculés.
  - Le moteur de formules (`#pdfrt`, en ES5) est incorporé au PDF. Acrobat Reader recalcule quand on modifie un champ.
  - `pdf-lib` (MIT) est inclus dans la page (`#pdflib`) et chargé à la demande.
- **Fichier .trame** : le document complet, à rouvrir dans Trame. Le menu ☰ permet aussi de reprendre un document de l'ancienne version, converti en diapositives.

## Installer

La release « trame » du dépôt contient :
- Android : `trame.apk`
- Windows : `Trame-Setup.exe`
- Mac : `Trame-mac-arm64.dmg` (Apple) ou `Trame-mac-x64.dmg` (Intel)
- Linux : `Trame.AppImage`

## Mises à jour

À chaque modification poussée, la page est publiée (`trame.html`, `trame-version.json`).

Les applis installées la récupèrent au démarrage : le bouton « Mise à jour disponible » apparaît, et un clic la télécharge et recharge Trame, sans réinstaller.

Si `trame/shell.json` augmente, le bouton propose la nouvelle appli :
- installation directe sur Android et Windows ;
- remplacement du fichier sur Linux ;
- image disque à ouvrir sur Mac.

Les documents restent sur l'appareil.
