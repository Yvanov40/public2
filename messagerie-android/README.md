# Messagerie

Répondeur visuel pour Android : les appels manqués sont renvoyés vers une ligne OVHcloud, dont le répondeur joue l'annonce et enregistre le message. L'appli interroge directement l'API d'OVH, sans serveur.

- `Ovh.kt` : API OVH (messages, son, transcription, annonce)
- `Reglages.kt` : données gardées sur le téléphone, clés OVH chiffrées
- `Releve.kt` : recherche des nouveaux messages toutes les 15 minutes, notifications
- `Voix.kt` : micro, voix de synthèse, messages de démonstration
- `Vue.kt`, `MainActivity.kt` : état et écrans

Tests : `gradle testDebugUnitTest` (captures des écrans dans `app/build/captures`).
APK : `gradle assembleRelease`, signé avec `MESSAGERIE_KEYSTORE` et `MESSAGERIE_KEYSTORE_PASSWORD`, sinon avec la clé de debug.

Aucune clé ne doit être ajoutée à ce dépôt, qui est public.
