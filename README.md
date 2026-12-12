# DVR Live

Application Android de capture vidéo avec enregistrement configurable et diffusion en direct.

## Objectifs validés
- Durée d'enregistrement configurable de 2 à 24 heures, par pas d'une heure.
- Enregistrement avec ou sans microphone, au choix de l'utilisateur.
- Aperçu caméra, démarrage et arrêt explicites, accès aux vidéos enregistrées.
- Diffusion en direct vers des plateformes compatibles, sous réserve des autorisations et de l'accès aux interfaces de diffusion de chaque plateforme (dont TikTok).

## Architecture prévue
Application Android native, CameraX pour la capture. Pour les longues durées : segments vidéo, contrôle de l'espace disponible, gestion des interruptions et service de premier plan avec notification visible lorsque nécessaire. Pas de capture dissimulée. Les vidéos restent sur l'appareil sauf export ou diffusion explicitement demandés.

## État du projet
Initialisation. Le prototype de capture locale doit être compilé et testé sur un appareil Android. L'enregistrement longue durée, la gestion de stockage et la diffusion en direct restent à implémenter et à valider. Aucun APK de production n'est disponible à ce stade.
