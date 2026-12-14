# VarOrga 360

Appli Android de photobooth 360 de Var Organisation (remplace Snap360).

## Ce que fait l'appli

- Plein écran avec l'aperçu de la caméra, gros bouton « Démarrer » (ou télécommande Bluetooth type selfie : touche volume)
- Compte à rebours, puis tournage de 5 à 15 s
- Ralenti si le téléphone le permet : essaie 240 ou 120 i/s, sinon passe à 60 puis 30 i/s. Le mode obtenu s'affiche en haut de l'écran
- Montage automatique : image de début, rush avec effet de vitesse, cadre/logo par-dessus, image de fin, musique en boucle. Format vertical 1080 x 1920
- Vidéo finale sur le téléphone + QR code pour l'invité
- Envoi automatique sur le Drive (`Mon Drive / VARORGA 360 / <date> <événement> [id]`) dès qu'il y a du réseau, même des heures après
- Galerie web par événement et page par vidéo (lien du QR code)

## Organisation des fichiers

| Dossier | Rôle |
|---|---|
| `app/` | Appli Android (Kotlin) |
| `apps-script/` | Serveur Google (envoi vers Drive + lecture pour la galerie) |
| `docs/` | Galerie web (GitHub Pages) |
| `.github/workflows/build.yml` | Fabrication automatique de l'appli (APK) à chaque modification |
| `tools/make_keystore.py` | Création de la clé de signature (une seule fois) |

## Mise en route (une seule fois)

### 1. Serveur Drive (Apps Script, compte var.organisation)
1. script.google.com > Nouveau projet « VarOrga 360 »
2. Copier `apps-script/Code.gs`. Dans Paramètres du projet, cocher « Afficher appsscript.json » et y copier `apps-script/appsscript.json`
3. Paramètres du projet > Propriétés du script : ajouter `SECRET` = un code long
4. Lancer la fonction `autoriser` et accepter les autorisations
5. Déployer > Nouveau déploiement > Application Web, exécuter en tant que « Moi », accès « Tout le monde ». Copier l'adresse `…/exec`

### 2. Galerie
Mettre l'adresse `…/exec` dans `docs/config.js`.

### 3. Appli sur le téléphone
1. Télécharger `VarOrga360.apk` depuis la dernière version (Releases du dépôt GitHub) sur le Motorola
2. Autoriser l'installation, installer
3. Réglages : coller l'adresse `…/exec`, le code secret, vérifier l'adresse de la galerie

## Musiques
Réserve de 10 musiques maximum (accueil > « Musiques en réserve »), copiées dans l'appli : elles marchent sans réseau.
Pas de Spotify : sa politique développeur interdit de synchroniser ses morceaux avec une vidéo.
Utiliser des musiques libres de droits ou dont on a les droits (les vidéos sont publiées et partagées par les invités).

## Préparer un événement
Nouvel événement : nom, date, durée, effet de vitesse, cadence, images (PNG vertical 1080 x 1920), et musique : un morceau fixe, aucune, ou choisie sur la borne à chaque vidéo.
Le cadre doit être un PNG **transparent** au centre, sinon il cache la vidéo.

## Limites connues de la version 1
- Pas de marche arrière (boomerang) : pas prévu par l'outil de montage d'Android, à ajouter plus tard
- Pas de partage sans réseau sur place (Quick Share / galerie locale) : le QR code fonctionne dès que la vidéo est envoyée
- Le ralenti à 120/240 i/s dépend de ce que le Motorola autorise aux applis : à vérifier au premier test
