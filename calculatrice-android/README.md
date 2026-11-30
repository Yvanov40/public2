# Calculatrice (Android)

Calculatrice Android (Kotlin, sans dépendance externe) :

- opérations de base `+ − × ÷` avec priorités respectées
- mode scientifique : `sin cos tan ln log √ π`, puissances `xʸ`, parenthèses, bascule DEG/RAD
- pourcentage, décimales à la française (virgule)
- aperçu du résultat en direct pendant la saisie
- historique des calculs (persistant, appui pour réutiliser le résultat)
- retour haptique, appui long sur `⌫` pour tout effacer

## Obtenir l'APK tout de suite

Le workflow GitHub Actions `.github/workflows/calculatrice-apk.yml` compile
l'APK automatiquement :

1. Ouvrir l'onglet **Actions** du dépôt
2. Choisir le workflow **« Calculatrice — compilation APK »**
3. Ouvrir l'exécution la plus récente (ou la lancer avec **Run workflow**)
4. Télécharger l'artefact **calculatrice-apk** en bas de la page
5. Dézipper puis installer `app-debug.apk` sur le téléphone
   (autoriser « installer des applications de sources inconnues »)

## Compilation manuelle

```bash
gradle -p calculatrice-android assembleDebug
# résultat : calculatrice-android/app/build/outputs/apk/debug/app-debug.apk
```

(ou ouvrir le dossier `calculatrice-android/` dans Android Studio et cliquer sur Run)
