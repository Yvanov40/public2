# Notes — appli Android

L'appli de prise de notes du dossier `notes/`, en APK. La page est exactement la même
(copiée dans l'APK à la compilation) ; l'appli ajoute :

- rappels en notification à l'heure des notes datées (9 h si pas d'heure), désactivables dans le menu ⋯ ;
- « Partager » depuis n'importe quelle appli → nouvelle note ;
- liens, numéros et e-mails ouverts dans l'appli prévue (navigateur, téléphone, mail) ;
- mise à jour depuis l'appli (menu ⋯ → Mise à jour, et vérification automatique au démarrage) ;
- copie de sécurité des notes dans les fichiers de l'appli, sauvegarde vers un fichier au choix.

Compilée par GitHub (workflow « APK Notes ») à chaque modification de `notes/` ou `notes-android/`.
Dernière version : release `notes`, fichier `notes.apk`.
