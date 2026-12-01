# Calculatrice (Android)

Feuille de calcul mobile (Kotlin, sans dépendance externe) — calculatrice multi-lignes
avec variables, tableaux et formules façon Excel :

- **Lignes multiples** calculées de haut en bas, résultat à droite de chaque ligne
- **Variables** : `tva = 20` puis `prix × (1+tva/100)`
- **Tableaux** insérables (grille A/B/C) : chaque case accepte un nombre ou une `=formule`
- **Formules** : `SOMME`, `MOYENNE`, `MIN`, `MAX`, `NB`, `ABS`, références (`A1`, `B3`),
  plages (`A1:A4`), plus `√`, `sin`, `cos`, `tan`, `ln`, `log`, `π`, `^`, `%`
- Barre de fonctions insérables au curseur, bascule DEG/RAD, retour haptique
- La feuille est sauvegardée automatiquement (réouverture fidèle)
- **Mise à jour dans l'appli** : le bouton ⇩ MAJ vérifie la dernière version
  (release GitHub, sinon `apk/version.json` sur `main`), télécharge l'APK et lance
  l'installation (autorisation « sources inconnues » demandée une seule fois)

## Obtenir l'APK tout de suite

Le workflow GitHub Actions `.github/workflows/calculatrice-apk.yml` compile
l'APK automatiquement :

1. Ouvrir l'onglet **Actions** du dépôt
2. Choisir le workflow **« Calculatrice — compilation APK »**
3. Ouvrir l'exécution la plus récente (ou la lancer avec **Run workflow**)
4. Télécharger l'artefact **calculatrice-apk** en bas de la page

La dernière version compilée est aussi déposée dans
`calculatrice-android/apk/calculatrice-debug.apk` (téléchargement direct).

## Publier une release GitHub

Le workflow `.github/workflows/calculatrice-release.yml` crée une release avec
l'APK en pièce jointe — c'est ce que lit le bouton ⇩ MAJ de l'appli :

- soit pousser un tag : `git tag v3.2 && git push origin v3.2`
- soit onglet **Actions → Calculatrice — publication (Release GitHub) → Run workflow**
  en indiquant la version (ex. `v3.2`)

## Compilation manuelle

```bash
gradle -p calculatrice-android assembleDebug
# résultat : calculatrice-android/app/build/outputs/apk/debug/app-debug.apk
```

(ou ouvrir le dossier `calculatrice-android/` dans Android Studio et cliquer sur Run)
