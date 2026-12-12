# DVR Live 0.4 — prototype de diffusion
La branche principale conserve la version 0.3.3 validée sur le téléphone. Le service CameraX DVR est inchangé.

- Écran Live distinct, une destination RTMP ou RTMPS à la fois.
- Le nom de plateforme est une aide visuelle : utiliser le serveur et la clé fournis par la plateforme, sans connexion OAuth ni API native.
- Résolutions 480p, 720p, 1080p, 30 fps, microphone facultatif, enregistrement MP4 simultané facultatif dans Films/DVRLive.
- Jusqu'à cinq tentatives de reconnexion ; clé non enregistrée dans les préférences ni dans le dépôt.
- Prototype limité au premier plan et écran allumé. Retour arrière ou mise en veille : arrêt du Live. Le DVR classique garde ses réglages existants.
- Le choix de carte SD, les limites 2–24 h et le service en arrière-plan ne sont pas encore intégrés au mode Live.

## Tests avant fusion
1. Compiler la branche et installer l'APK de test.
2. Régression DVR 10 minutes écran verrouillé (gestion manuelle des applications Honor), arrêt et lecture.
3. Tester Live sur une destination privée avec autorisation caméra, audio activé et désactivé, chaque résolution compatible.
4. Vérifier le MP4 local et tester coupure/reprise du réseau.
5. Vérifier que quitter le mode Live arrête le flux et libère la caméra, puis redémarrer le DVR classique.
6. Ne fusionner qu'après validation sur le téléphone. Ne jamais publier de clé de diffusion.
