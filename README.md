<!--

    The MIT License
    Copyright © 2024-2026 Agence du Numérique en Santé (ANS)

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in
    all copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
    THE SOFTWARE.

-->
# Exemple de mis en œuvre d'un Proxy eSanté

## Fonctionalités implémentées

1. Authentification auprès de ProSantéConnect par le flux CIBA en mTLS ou "Basic Auth"
2. Echange du jeton PSC par un jeton d'API à longue durée de vie en mTLS
   - 4 heures dans le cas de l'API de vérification de la conformité :
   - le hash du certificat utilisé pour l'échange du jeton est ajouté dans le claim cnf du jeton d'API.
3. Gestion de la session du proxy par utilisateur/LPS et production d'un cookie de session
4. Contrôle d'accès sur le endpoint '/send' du cookie de session.
5. Deconnexion explicite de l'utilisateur avec appel au endpoint /logout de ProSantéConnect
6. Collecte des traces des actions de connexion, déconnnexion et appels aux endpoint /send
7. Restitution des traces sur le endpoint /traces au format JSON.

## Ne comprend pas :

1. Expiration de session (Remplacer le composant ReactiveMapSessionRepository (Gestion des sessions en mémoire pour l'exemple)
   par le composant ReactiveRedisIndexedSessionRepository pour gérer nativement l'expiration de session et émettre les évenements SessionDestroyedEvent
2. Revocation des jeton d'API à l'expiration de session et à la déconnexion
3. Rafaichissement automatique des jetons d'API (le rafraîchissement explicite est possible par `POST /refresh`, voir plus bas).
4. Persistance des traces.

# Évolutions de la branche `feature/proxy-dmp-desir-auth-appli`

Cette branche ajoute au proxy le flux Authorization Code de Pro Santé Connect et sa sécurisation, les routes vers les API DMP et DESIR, et des traces de performance du flux CIBA. Le détail (configuration, choix, mesures) se trouve dans [MODIFICATIONS-2026-11-23.md](MODIFICATIONS-2026-11-23.md).

Application de démonstration qui utilise ces évolutions (connexion PSC, session nomade, INSi, DMP, ordonnance
numérique) : [deii-lgo-session-nomade-web](https://github.com/ansforge/deii-lgo-session-nomade-web) (branche
`feature/poc-lps-web`), et son client lourd [deii-session-nomade-client-lourd](https://github.com/ansforge/deii-session-nomade-client-lourd).

## Endpoints du proxy

| Endpoint | Rôle | Statut |
|---|---|---|
| `POST /connect` | Authentification PSC par le flux CIBA | existant |
| `GET /authorize` | Lance le flux Authorization Code : redirige le navigateur vers la mire PSC | **nouveau** |
| `GET /callback` | Retour de PSC : échange du code PSC, token exchanges, ouverture de la session | **nouveau** |
| `POST /session/exchange` | Échange du code à usage unique contre la session du proxy (de serveur à serveur) | **nouveau** |
| `GET /userinfo` | Userinfo PSC de l'utilisateur de la session (en mTLS) | **nouveau** |
| `POST /refresh` | Rafraîchit le jeton PSC et refait les token exchanges | **nouveau** |
| `/send/<route>/**` | Appel d'une API aval avec le jeton d'API de la session | existant, nouvelles routes |
| `DELETE /disconnect` | Déconnexion | existant |
| `GET /traces` | Traces au format JSON | existant |

La session du proxy est portée par le cookie `proxy_session_id` (durée maximale : `spring.session.timeout`, 4 h).

## 1. Flux Authorization Code (code flow) PSC

En plus du flux CIBA, le proxy peut conduire une authentification PSC « navigateur » pour le compte d'un logiciel :

1. le logiciel redirige le navigateur vers `GET /authorize?clientId=…&redirectUri=…&state=…&nonce=…&postAuthRedirect=…&appId=…[&prompt=login]` ;
2. le proxy redirige vers la mire PSC (e-CPS, MIE…) ;
3. PSC rappelle `GET /callback` : le proxy échange le code PSC contre les jetons en mTLS avec le certificat du client, réalise les token exchanges des routes, puis ouvre la session ;
4. le proxy redirige le navigateur vers `postAuthRedirect` (voir §2).

**Changement d'utilisateur depuis le même navigateur** (poste partagé) :

- `prompt=login` (paramètre facultatif de `/authorize`, seule valeur admise ; sinon 400) est transmis à PSC, qui
  redemande l'authentification au lieu de reconnecter l'utilisateur précédent par sa session SSO.
- Un navigateur qui arrive sur `/authorize` avec une session déjà authentifiée (cookie `proxy_session_id`) n'est
  pas rattaché à cette session : le proxy expire le cookie et le renvoie sur `/authorize` (mêmes paramètres), la
  nouvelle connexion obtient une **session neuve**. L'ancienne reste intacte pour les postes qui la référencent.
  Sans cela, les jetons du nouvel utilisateur remplaçaient ceux du précédent dans sa session, encore utilisée
  par ses autres postes (refus DMP `DMPInvalidNameID` : VIHF et jeton PSC d'identifiants nationaux différents).

**Portée du défaut corrigé (code flow uniquement, avec ou sans session nomade)** :

- La session du proxy est identifiée par le cookie `proxy_session_id` (`CookieWebSessionIdResolver`). En code
  flow, c'est le **navigateur** qui passe par `/authorize` et `/callback` : il reçoit ce cookie et le renvoie à
  toute connexion suivante, quelle que soit l'application.
- Avant la correction, `/callback` remplaçait les jetons PSC et d'API (`PSC_SESSION`, `BACKEND_AUTH_ATTR`) d'une
  session déjà authentifiée, sans contrôle. Le défaut touchait donc aussi deux applications utilisant le même
  proxy dans **le même profil de navigateur** (les cookies sont communs aux onglets et fenêtres d'un profil) :
  A se connecte à l'appli 1 (session S1, mémorisée par l'appli 1), B se connecte à l'appli 2 dans un autre
  onglet ; le navigateur présente S1, qui reçoit les jetons de B et le `clientId` de l'appli 2. Conséquence pour
  l'appli 1 :
  - `appId` différent : ses JWT sont ensuite refusés (perte d'accès, sans usurpation) ;
  - même `appId`, ou ancien mode sans `appId` : elle appelle les API **avec l'identité de B**.
- Navigation privée, autre profil ou autre navigateur : cookies distincts, pas d'impact.
- **CIBA** n'était pas concerné : `POST /connect` est appelé de serveur à serveur (le cookie revient au client
  HTTP du logiciel, pas à un navigateur partagé), et une session déjà démarrée est refusée (`Reconnect`) au
  lieu d'être écrasée. Un logiciel qui partagerait une même réserve de cookies entre ses utilisateurs recevrait
  ce refus : défaut de fonctionnement, pas substitution d'identité.

La correction aligne le code flow sur CIBA (jamais de remplacement des jetons d'une session authentifiée) ; en
code flow, une session neuve est ouverte plutôt qu'un refus, car le cookie appartient à un navigateur partagé.

`POST /refresh` permet de renouveler l'access token PSC (et les jetons d'API) sans nouvelle authentification. `GET /userinfo` renvoie les claims userinfo PSC de la session, utiles pour alimenter les assertions des API (VIHF) ; les jetons eux-mêmes ne sont jamais exposés.

## 2. Sécurisation du code flow : code à usage unique et JWT signé

**Problème de départ :** le proxy renvoyait `proxy_session_id` dans l'URL de retour. Cet identifiant vaut jeton au porteur (accès à `/send` pendant 4 h) et peut fuiter (historique, journaux, en-tête `Referer`).

**Mode sécurisé**, activé par le paramètre `appId` de `/authorize` :

- `/callback` redirige vers `postAuthRedirect?code=…&state=…` : code aléatoire de 256 bits, valable 30 s, **à usage unique**, lié à l'application ; le `state` OIDC est renvoyé pour vérification ;
- le logiciel échange ce code de serveur à serveur :

  ```
  POST /session/exchange   (application/x-www-form-urlencoded)
    code=…
    client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer
    client_assertion=<JWT signé>
  → 200 {"proxy_session_id": "…", "session_state": "…", "national_id": "…"}
  → 401 invalid_client | 400 invalid_grant
  ```

- le logiciel s'authentifie par un **JWT signé** (`private_key_jwt`, RFC 7523), ES256 ou RS256 : `iss` = `sub` = identifiant de l'application, `aud` = audience du proxy, durée de vie ≤ 5 min, `jti` à usage unique. Le proxy vérifie la signature avec la clé publique déclarée ;
- **JWT exigé sur chaque appel** : pour une session ouverte avec `appId`, `/send/**`, `/userinfo`, `/refresh` et `/disconnect` exigent l'en-tête `Client-Assertion: <JWT neuf>`. Sinon : 401 `invalid_client` et rien n'est transmis à l'API. L'en-tête est retiré avant la transmission. Un `proxy_session_id` volé ne suffit donc plus.

Les sessions CIBA et les sessions Authorization Code sans `appId` ne sont pas concernées.

```yaml
proxy-auth:
  audience: psc-edc-proxy
  code-ttl-seconds: 30
  allow-session-id-in-redirect: false   # refuse l'ancien retour (proxy_session_id dans l'URL)
  applications:
    mon-logiciel:
      public-key-file: /usr/app/config/mon-logiciel.pub.pem
```

Sans section `proxy-auth`, le comportement historique est conservé.

## 3. Routes DMP et DESIR, token exchange par route

Nouvelles routes de référence (environnements de test) :

| Route | Appel proxy | API aval | Token exchange |
|---|---|---|---|
| `dmp` | `/send/dmp/**` | `…/si-dmp-server/v2/services/**` (API LPS DMP) | IdP DMP, `scope` `API_LPS_DMP`, `subject_token_type` jwt |
| `desir` | `/send/desir`, `/send/desir/**` | `…/lps/**` (Ameli : INSi…) | IdP Ameli, `scope` `all`, `subject_token_type` jwt |

Le token exchange (RFC 8693) est désormais **paramétrable par route** dans `spring.cloud.gateway.routes[].metadata` :

| Métadonnée | Défaut | Effet |
|---|---|---|
| `token-exchange-endpoint` | — (obligatoire) | URL du token exchange, contrôlée au démarrage |
| `token-exchange-scope` | pas de `scope` | paramètre `scope` |
| `token-exchange-subject-issuer` | `psc` | `""` = paramètre non envoyé |
| `token-exchange-subject-token-type` | `…:access_token` | URN du `subject_token_type` |
| `token-exchange-optional` | `false` | un échec ignore la route au lieu de faire échouer la connexion |
| `token-exchange-p12-file` / `-p12-password` | certificat de la session | certificat dédié au token exchange |
| `token-exchange-client-id` | `client_id` de la session | `client_id` dédié |

Sans ces métadonnées, une route garde le comportement d'origine. La réponse du token exchange est lue de façon générique (`id_token`, `refresh_token` facultatifs).

Filtres recommandés, pour ne transmettre aux API ni le cookie du proxy ni les en-têtes `X-Forwarded-*` (rejetés par le service bus d'Ameli) :

```yaml
spring:
  cloud:
    gateway:
      default-filters:
        - RemoveRequestHeader=Cookie
      x-forwarded:
        enabled: false
      forwarded:
        enabled: false
```

Les API DMP et Ameli utilisent des certificats serveur IGC-Santé : leurs autorités de certification doivent être ajoutées au truststore (voir « Autorités de certification »).

## 4. Traces de performance du flux CIBA (polling)

Le `/connect` journalise en `INFO` des lignes préfixées par `[connect timing]` :

```
[connect timing] CIBA OK : intervalle PSC = 5 s, 3 appel(s) /token, attente CIBA = 15437 ms (dernier appel /token = 267 ms)
[connect timing]   token exchange dmp : OK en 329 ms
[connect timing]   token exchange desir : OK en 704 ms
[connect timing] client <client_id> : PSC token -> fin des token exchanges = 1382 ms | /connect total = 20692 ms (dont CIBA = 19310 ms)
[connect timing] validation e-CPS (auth_time PSC 10:22:41Z) -> fin des token exchanges ≈ 2312 ms (...)
```

- **polling CIBA** : intervalle imposé par PSC, nombre d'appels `/token`, durée totale de l'attente et du dernier appel ;
- **token exchanges** : durée de chacun, OK ou ÉCHEC ;
- **délai ressenti après validation sur l'e-CPS** : calculé à partir du claim `auth_time` du jeton PSC (précision ±1 s).

Ces traces ne couvrent pas encore le flux Authorization Code (`/callback`).

## Tests

97 tests, dont les nouveaux : `AuthorizationCodeFlowTests` (code flow, `/userinfo`, code à usage unique, JWT signé, `prompt=login`, session neuve pour une nouvelle connexion), `ExchangeCodeServiceTest`, `BackendTest`, `BackendAuthenticationServiceTest`, `PSCSessionAuthTimeTest`. La clé `src/test/resources/test-app-key.*.pem` est réservée aux tests.

```bash
mvn -B package -Dlicense.skip=true
```

`-Dlicense.skip=true` : la vérification des en-têtes de licence échouait déjà sur `main` (voir « Build »).

# Build

## Que faire si le build échoue avec le message `Some files do not have the expected license header. Run license:format to update them.` ?

1.  Rectifier les en-têtes à l'aide de cette commande :  

	```bash
	mvn validate license:format
	```
	
1.  Vérifier puis committer les changements

## Construction de l'image docker

Exécuter la commande suivante à la racine du projet:

```bash
docker build . -t ans.gouv.fr/psc-edc-proxy-esante
```

# Exécution

## En ligne de commande

Lancer la ligne de commande ci-dessous, où <LEVEL> peut être :

* `OFF`
* `ERROR`
* `WARN`
* `INFO`
* `DEBUG`
* `TRACE`

```bash
java -Dlogging.level.fr.gouv.ans=<LEVEL> -Dspring.config.location=/path/to/cfg/application.yml -jar psc-esante-proxy-example-0.0.1-SNAPSHOT.jar
```

## En déployant l'image docker

L'image de cette branche est publiée sur le registre GitHub à chaque push :
`ghcr.io/ansforge/psc-edc-proxy-esante:feature-proxy-dmp-desir-auth-appli` (et une étiquette par commit).
Les exemples ci-dessous utilisent le nom local `ans.gouv.fr/psc-edc-proxy-esante` (image construite avec
`docker build`) : le remplacer par le nom publié.

Déploiement complet **proxy + application de démonstration** (docker-compose, configuration et certificats
montés en volume, points d'attention) : [deii-lgo-session-nomade-web, dossier deploiement](https://github.com/ansforge/deii-lgo-session-nomade-web/tree/feature/poc-lps-web/deploiement).

Pour déployer le proxy sous forme de container Docker, il faut lui fournir un fichier de configuration monté
sur le chemin `/usr/app/config/application.yml`.

```bash
docker run -v /host/path/to/configuration/application.yml:/usr/app/config/application.yml ans.gouv.fr/psc-edc-proxy-esante
```

### Débuggage

Les logs de debug du code applicatif peuvent être activés en définissant la variable LOG_LEVEL avec la valeur `DEBUG`

```bash
docker run -e LOG_LEVEL=DEBUG -v /host/path/to/configuration/application.yml:/usr/app/config/application.yml ans.gouv.fr/psc-edc-proxy-esante
```

### Configuration

Voir fichier exemple : src/test/resources/application.yml


### Autorités de certification

Si vous souhaitez ajouter des autorités de certification spécifiques à votre environnement à celles qui
sont automatiquement reconnues, vous pouvez ajouter les paramètres `-v /path/to/AC/directory:/certificates -e USE_SYSTEM_CA_CERTS=1`

```bash
docker run -v /path/to/AC/directory:/certificates -e USE_SYSTEM_CA_CERTS=1 -v /host/path/to/configuration/application.yml:/usr/app/config/application.yml ans.gouv.fr/psc-edc-proxy-esante
```

Le répertoire /path/to/AC/directory doit contenir le ou les certificat(s) 
au format PEM avec l'extension `.crt`.

