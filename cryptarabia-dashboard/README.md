# Cryptarabia Live — tableau de bord Facebook en direct (Android + Windows)

Application Android (Kotlin + Jetpack Compose) qui suit en direct la Page Facebook Cryptarabia,
détaille chaque vidéo et Reel, et transforme les chiffres en conclusions et actions concrètes.

## Écrans
- **Direct** : abonnés en temps réel (+X sur la dernière heure / depuis l'ouverture), actions urgentes,
  vidéos récentes avec vues gagnées et vues/heure mesurées, KPI 7 jours vs 7 jours précédents,
  courbes des vues et des abonnés gagnés/perdus.
- **Vidéos** : toutes les vidéos et Reels, filtres et tris (vues, vues/h, accroche 3 s, complétion, engagement, partages).
  Détail : comparaison à la médiane, courbe de rétention (avec repère 3 s et plus forte chute), entonnoir 3 s → 10 s → 15 s → 30 s → complète,
  origine des vues, organique/payé, réactions, âge/genre, régions, toutes les métriques brutes.
- **Posts** : chaque publication (vues, couverture, réactions, commentaires, partages, clics, engagement).
- **Analyse** : recommandations priorisées (viralité, accroche, décrochage, durée idéale, meilleurs créneaux et jours,
  format gagnant, partages/commentaires, croissance et désabonnements, vidéos qui convertissent, rythme, audience),
  heatmap jour × heure, vues selon la durée, par format, rétention type.
- **Alertes** (arrière-plan, toutes les 15 min) : vidéo qui décolle, cap d'abonnés franchi.

## Installer
Chaque push construit les deux versions via GitHub Actions et les publie dans la pré-version **dashboard-latest**
(onglet *Releases* du dépôt) :
- **Android** : `Cryptarabia-Live.apk` — à télécharger sur le téléphone, puis autoriser l'installation.
- **Windows** : `Cryptarabia-Live-Windows.msi` (installateur, raccourci dans le menu Démarrer) ou
  `Cryptarabia-Live-Windows-portable.zip` (dézipper puis lancer `Cryptarabia Live.exe`).
  L'app n'est pas signée : Windows SmartScreen peut afficher « Windows a protégé votre ordinateur » →
  « Informations complémentaires » → « Exécuter quand même ».

Sur Windows, fermer la fenêtre garde l'app active dans la zone de notification (près de l'horloge) pour
continuer la surveillance et envoyer les alertes ; « Quitter » dans le menu de l'icône la ferme vraiment.
Les réglages sont dans `%APPDATA%\CryptarabiaLive`.

## Connexion à Facebook
1. developers.facebook.com → créer une app (type Business) avec le compte admin de la Page.
2. Explorateur de l'API Graph → jeton d'utilisateur avec `pages_show_list`, `pages_read_engagement`,
   `read_insights`, `pages_read_user_content`.
3. Outil de débogage des jetons → « Prolonger le jeton d'accès » (les jetons de Page dérivés n'expirent pas).
4. Dans l'app : Réglages → coller le jeton → « Charger mes Pages » → choisir Cryptarabia.

Le jeton reste sur le téléphone (stockage privé, exclu des sauvegardes) et n'est envoyé qu'à `graph.facebook.com`.

## « Temps réel » : ce qui est réellement possible
L'API Graph n'offre pas de flux en continu pour les statistiques : l'app interroge l'API à l'intervalle choisi
(30 s à 5 min). Abonnés et vues bougent presque en direct ; rétention, démographie et métriques de Page
sont recalculées par Meta avec un délai (minutes à heures).

## Développement
- `core/` : Kotlin/JVM pur — client Graph API (Batch API, détection automatique des noms de métriques
  quand Meta en retire), modèles, moteur d'analyse. Tests : `CORE_ONLY=1 ./gradlew :core:test`.
- `shared-ui/` : écrans, graphiques, thème et logique du tableau de bord, compilés à la fois par l'app Android
  et par l'app Windows (seuls les petits fichiers `platform/Platform.kt` diffèrent : images, liens, retour).
- `app/` : app Android. Build : `./gradlew :app:assembleRelease` (SDK Android requis).
- `desktop/` : app Windows (Compose Desktop). Lancer : `SKIP_ANDROID=1 ./gradlew :desktop:run` ;
  installateur : `:desktop:packageMsi` (à exécuter sous Windows).
