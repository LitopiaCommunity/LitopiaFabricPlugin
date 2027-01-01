# Litopia Services

Mod Fabric du serveur Minecraft de Litopia (Minecraft 26.4.1, Java 25). Il ne s'installe que sur le serveur :
les joueurs n'ont rien à ajouter. Il a deux parties, indépendantes l'une de l'autre :

- **Pont Discord** : les arrivées, départs, messages et morts sont recopiés dans un salon Discord, et les messages
  de ce salon apparaissent dans le jeu. L'icône est toujours la tête du joueur concerné, fournie par
  [mc-heads.net](https://mc-heads.net).
- **Flux vers le site** : le site s'y connecte pour connaître les joueurs présents et leurs statistiques en direct.

## Configuration

Au premier démarrage, le mod crée `config/litopia-services.json` :

```json
{
  "discord": {
    "enabled": true,
    "botToken": "",
    "channelId": "",
    "webhookUrl": ""
  },
  "site": {
    "enabled": true,
    "bindAddress": "0.0.0.0",
    "port": 8110,
    "token": ""
  }
}
```

| Champ | Rôle |
| --- | --- |
| `discord.botToken` | Jeton du bot qui lit le salon. |
| `discord.channelId` | Identifiant du salon à relier. |
| `discord.webhookUrl` | Webhook de ce même salon, par lequel le jeu écrit. |
| `site.bindAddress`, `site.port` | Adresse et port d'écoute du flux. |
| `site.token` | Jeton que le site doit présenter. Il ne donne accès qu'à ce flux et n'expire pas. |

Une partie dont une valeur est vide reste éteinte, et le journal dit laquelle. Un changement demande un redémarrage.
Ce fichier contient des secrets : il ne doit pas être publié.

Pour créer un jeton du site : `openssl rand -hex 32`.

Le bot doit voir le salon, et l'option **Message Content Intent** doit être activée pour lui sur
<https://discord.com/developers/applications>. Le mod ne touche ni à ses commandes ni à son profil : le même bot peut
servir ailleurs.

## Flux vers le site

`GET /events` avec l'en-tête `Authorization: Bearer <jeton>` ouvre un flux « Server-Sent Events ».
Sans le bon jeton, la réponse est 401.

| Évènement | Quand |
| --- | --- |
| `hello` | À la connexion : monde, version, joueurs présents. |
| `player-join` | Un joueur arrive. |
| `player-stats` | Toutes ses statistiques. `reason` vaut `sync` (envoyé après `hello` pour chaque joueur vu depuis le démarrage), `join` ou `leave`. Avec sa vie et son armure s'il est connecté. |
| `player-live` | Toutes les 2 s si une statistique, la vie ou l'armure a changé, sinon une fois par minute. Contient les totaux, la vie, l'armure et, dans `stats`, seulement les statistiques qui ont changé. |
| `player-leave` | Un joueur part. |

Toutes les valeurs sont des totaux cumulés, jamais des écarts : poser chaque `stats` de `player-live` par-dessus celles
du dernier `player-stats` redonne l'état exact. Les durées qui avancent toutes seules (temps de jeu, temps depuis la
dernière mort…) ne déclenchent pas d'envoi à elles seules : elles partent avec le changement suivant, ou au bout
d'une minute.

La vie et l'armure sont celles de l'instant, depuis la version 2.2 : `health` et `maxHealth` en points de vie (2 par
cœur, `health` vaut 0 pour un joueur mort), `armor` en points d'armure (de 0 à 30). Un joueur reparti n'en a pas.

`world` est le nom du dossier du monde (`level-name` dans `server.properties`). Il doit changer à chaque saison, sinon
le site confondrait leurs statistiques.

Un commentaire `: ping` part toutes les 15 s. Un abonné trop lent est coupé et doit se reconnecter : il reçoit alors
l'état complet.

Le flux est en HTTP simple : le port ne doit être joignable que par le site, pas depuis Internet.

## Construire

Il faut un JDK 25.

```sh
./gradlew build                 # le jar dans build/libs/, après tous les essais
./gradlew test                  # essais sans serveur, avec un faux Discord local
./gradlew runGameTest           # essais dans un vrai serveur, avec un faux joueur
./gradlew runFinalJarGameTest   # les mêmes, avec le jar final installé comme en production
./gradlew runServer             # serveur local dans run/ ; demande d'accepter le CLUF de Minecraft
```

Pour publier : changer `version` dans `gradle.properties`, puis pousser un tag du même numéro (`v2.1.0`). GitHub
construit le jar et le joint à la version.

## Installer sur AMP

1. Arrêter l'instance Minecraft.
2. Dans le gestionnaire de fichiers, déposer `litopia-services-<version>.jar` dans `mods/`, à la place de l'ancien.
   [Fabric API](https://modrinth.com/mod/fabric-api) doit s'y trouver aussi.
3. Démarrer, puis arrêter : `config/litopia-services.json` est créé.
4. Remplir ce fichier et redémarrer. Le journal doit afficher « Pont Discord allumé » et « Flux vers le site ouvert ».

## Licence

[GPL-3.0](LICENSE)
