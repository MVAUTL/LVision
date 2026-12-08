# LVision

LVision est un prototype d’assistance visuelle pour les personnes malvoyantes, conçu autour des lunettes connectées Ray-Ban Meta. Les lunettes fournissent l’image et l’application Android pilote la capture et la lecture vocale. Le Pixel 8 Pro sert de support de développement et de test.

- Lecture de texte depuis les lunettes, avec OCR local hors ligne.
- Lecture et description assistées par ChatGPT selon la configuration et la connexion.
- Commandes vocales et raccourci facultatif via Volume +.
- Connexion automatique aux lunettes déjà autorisées dans Meta AI.

## Tester le prototype

1. Ouvre le projet dans Android Studio avec le SDK Android 37 et un JDK 25.
2. Associe les lunettes dans Meta AI. Configure le mode développeur pour utiliser cette version de développement et autorise LVision à accéder à la caméra.
3. Lance le module `app` sur ton appareil Android, puis ouvre LVision avec les lunettes allumées.

## Versions

Chaque changement intégré à `main` lance la compilation et les tests unitaires dans GitHub Actions. Une exécution réussie publie une version des sources `v2.0.N`, où `N` correspond au numéro d’exécution du workflow. Les notes sont générées par GitHub.

## Licence

Le code de LVision est public sous [PolyForm Noncommercial 1.0.0](LICENSE.md). Cette licence autorise notamment l’utilisation, la modification et le partage à des fins non commerciales. Les dépendances tierces restent soumises à leurs propres licences.
