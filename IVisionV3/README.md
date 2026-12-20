# IVision V4 · bêta 1

Le dossier conserve son nom IVisionV3 et l’identifiant Android fr.ivision.v3 pour mettre à jour l’installation existante et conserver ses préférences.

## Installation

Utiliser JDK 21 et Android SDK 37. Depuis ce dossier, lancer `./gradlew :app:testDebugUnitTest :app:assembleDebug` puis installer le paquet de débogage sur Android 13 ou supérieur avec la même signature que la version précédente.

## Lunettes et annonces

Cette bêta utilise encore Visor 3.5.1 et Visor Kit 0.1.3 pour communiquer avec les Ray-Ban. Conserver Visor installé et associé. Dans Visor, ouvrir Settings → Notifications and calls. Désactiver Notifications on the glasses, Announce calls et Calendar alerts pour éviter les doublons.

Dans IVision, autoriser les notifications et le téléphone. Les annonces prioritaires sont filtrées localement. Les notifications en arrière-plan nécessitent la liaison Visor, le port des lunettes confirmé et la sortie multimédia des Ray-Ban. Elles sont suspendues pendant les appels. La file en mémoire expire après deux minutes. Le filtrage des codes sensibles reste heuristique.

La sonnerie peut déclencher une annonce générique en arrière-plan sur la sortie audio des lunettes. La réponse vocale nécessite IVision au premier plan, un micro autorisé et la reconnaissance locale disponible. Aucune réponse automatique sans accord vocal.

## Vérification manuelle

- Téléphone verrouillé et lunettes portées, recevoir un message urgent avec du texte fictif. Vérifier une seule annonce.
- Retirer les lunettes, puis vérifier qu’aucun texte privé ne sort du haut-parleur du téléphone.
- Appeler le Pixel, vérifier une seule annonce et laisser sonner sans répondre.
- Vérifier le retour de la vidéo et de Gemini Live après l’appel.

Les secrets restent sur le téléphone. Les sources adaptées de TupoVisionFR sont décrites dans THIRD_PARTY_NOTICES.txt.
