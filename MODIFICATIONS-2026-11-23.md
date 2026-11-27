# Modifications du proxy — du 23 au 27/11/2026

Branche : `feature/proxy-dmp-desir-auth-appli` (commits `e4bb7f8` et `dd7809b`). Synthèse dans le [README](README.md).

Mis à jour le 27/11/2026 : §9 à §14 ajoutés, §4 et §6 actualisés.

## Résumé

| # | Sujet | Type |
|---|---|---|
| 1 | Faute de frappe dans l'URL du token exchange (`serveur` → `server`) | configuration |
| 2 | Truststore avec les AC IGC-Santé (test et production) | environnement |
| 3 | Paramètres de token exchange propres à chaque route | code |
| 4 | Ajout des routes DMP et DESIR | configuration |
| 5 | Token exchange optionnel par route | code |
| 6 | Certificat `.p12` et `client_id` dédiés par route | code |
| 7 | Traces de temps du `/connect` (`[connect timing]`) | code |
| 8 | Affichage des accents dans la console | script de démarrage |
| 9 | Délai après validation e-CPS (`auth_time`) | code |
| 10 | DMP : certificat et `client_id` de la session, token exchange obligatoire | configuration |
| 11 | Cookie de session et en-têtes `X-Forwarded-*` non transmis aux API | configuration |
| 12 | Report dans la configuration Docker | configuration |
| 13 | Nouvelle route `GET /userinfo` | code |
| 14 | Code à usage unique et authentification de l'application (JWT signé) | code + configuration |

---

## 1. Correction de l'URL du token exchange

**Symptôme :** `UnknownHostException: auth.serveur.api.edc-psc.esante.gouv.fr` au `/connect`.

**Cause :** faute de frappe dans `config-prod/application.yml` : `auth.serveur.api…` au lieu de `auth.server.api…`.

**Correction :** URL corrigée dans `config-prod/application.yml`. `application-local.yml` était déjà correct.

## 2. Truststore IGC-Santé

**Symptôme :** `PKIX path building failed … unable to find valid certification path`.

**Cause :** les serveurs utilisent des certificats émis par l'IGC-Santé, que la JVM ne connaît pas :

| Serveur | AC |
|---|---|
| `auth.server.api.edc-psc.esante.gouv.fr` | IGC-Santé **TEST** (`TEST AC IGC-SANTE ELEMENTAIRE ORGANISATIONS`) |
| DMP `*.dev1.dmp.gouv.fr`, Ameli `qualiflps-*-tlsm.ameli.fr` | IGC-Santé **production** (`AC IGC-SANTE ELEMENTAIRE ORGANISATIONS`) |

**Correction :**
- Nouveau fichier `config-prod/truststore.p12` (PKCS12, mot de passe `changeit`, 117 entrées) :
  - les AC publiques du JDK 24 (`cacerts`) ;
  - les 2 AC IGC-Santé **test**, extraites de `lps1_CS.p12` ;
  - les 2 AC IGC-Santé **production**, extraites de la chaîne TLS envoyée par Ameli. ⚠️ Empreinte SHA-256 de la racine (`2D:9E:22:CA:…:96:7F`) **à vérifier** auprès de la publication officielle de l'IGC-Santé.
- `start-proxy.ps1` passe `-Djavax.net.ssl.trustStore=config-prod/truststore.p12` (+ mot de passe et type).
- Aucune modification du code Java : le mTLS utilise déjà le truststore par défaut de la JVM.

À noter : les 4 serveurs DMP/Ameli **acceptent** les certificats clients de l'IGC-Santé de test.

## 3. Paramètres de token exchange propres à chaque route

Avant, toutes les routes envoyaient la même requête : `subject_issuer=psc`, `subject_token_type=access_token`, sans `scope`. De plus, la réponse devait obligatoirement contenir un `id_token`, un `refresh_token` et `refresh_expires_in`, sinon le proxy plantait.

### Nouvelles métadonnées de route (`spring.cloud.gateway.routes[].metadata`)

| Métadonnée | Obligatoire | Défaut | Effet |
|---|---|---|---|
| `token-exchange-endpoint` | oui | — | URL du token exchange. Absente → erreur au démarrage (nouveau contrôle). |
| `token-exchange-scope` | non | pas de `scope` | valeur du paramètre `scope` |
| `token-exchange-subject-issuer` | non | `psc` | valeur de `subject_issuer` ; `""` → paramètre **non envoyé** |
| `token-exchange-subject-token-type` | non | `urn:ietf:params:oauth:token-type:access_token` | URN du `subject_token_type` |
| `token-exchange-optional` | non | `false` | voir §5 |
| `token-exchange-p12-file` / `token-exchange-p12-password` | non (les deux ensemble) | certificat de la session | voir §6 |
| `token-exchange-client-id` | non | `client_id` de la session | voir §6 |

Sans ces nouvelles métadonnées, une route garde **exactement le comportement d'avant** (cas de `apipsc`).

### Fichiers

- **`service/Backend.java`** : lecture et validation des métadonnées (`exchangeScope()`, `exchangeSubjectIssuer()`, `exchangeSubjectTokenType()`, `exchangeOptional()`, `exchangeCredential()`, `exchangeClientId()`). Contrôle au démarrage : endpoint présent ; mot de passe présent si un `.p12` dédié est déclaré.
- **`service/TokenExchangeProcess.java`** :
  - construit la requête à partir des métadonnées de la route ;
  - lit la réponse de façon générique (RFC 8693) : `id_token`, `refresh_token` et `refresh_expires_in` deviennent facultatifs (DMP et Ameli ne les renvoient pas forcément) ;
  - le message d'erreur technique indique la route concernée.

## 4. Routes DMP et DESIR (`config-prod/application-local.yml`)

| Route | Appel proxy | Backend | Token exchange |
|---|---|---|---|
| `apipsc` | `/send/apipsc/{endpoint}` | mockservice Platines | inchangé |
| `dmp` | `/send/dmp/**` | `https://api-lps.dev1.dmp.gouv.fr/si-dmp-server/v2/services/**` | `https://auth-lps.dev1.dmp.gouv.fr/api-lps/oauth/token` |
| `desir` | `/send/desir` et `/send/desir/**` | `https://qualiflps-services-ps-tlsm.ameli.fr/lps/**` | `https://qualiflps-auth-services-ps-tlsm.ameli.fr/token-exchange` |

Paramètres du token exchange :

| Paramètre | apipsc | dmp | desir |
|---|---|---|---|
| `subject_token_type` | `…:access_token` | `…:jwt` | `…:jwt` |
| `scope` | — | `API_LPS_DMP` | `all` |
| `subject_issuer` | `psc` | non envoyé | non envoyé |
| optionnel | non | non (oui jusqu'au 26/11, voir §10) | non |
| certificat / client_id | session | session (dédiés jusqu'au 26/11, voir §10) | session |

Exemple (secrets masqués) :

```yaml
- id: dmp
  uri: "https://api-lps.dev1.dmp.gouv.fr"
  predicates:
    - Path=/send/dmp/**
  filters:
    - RewritePath=/send/dmp(?<rest>/?.*), /si-dmp-server/v2/services$\{rest}
  metadata:
    token-exchange-endpoint: https://auth-lps.dev1.dmp.gouv.fr/api-lps/oauth/token
    token-exchange-scope: API_LPS_DMP
    token-exchange-subject-token-type: urn:ietf:params:oauth:token-type:jwt
    token-exchange-subject-issuer: ""
```

Configuration Docker : voir §12.

## 5. Token exchange optionnel par route

**Besoin :** l'erreur 401 du DMP (client pas encore autorisé) ne doit pas faire échouer le `/connect`.

- **`service/BackendAuthenticationService.java`** : si le token exchange d'une route marquée `token-exchange-optional: "true"` échoue (erreur fonctionnelle, technique ou backend indisponible), la route est ignorée avec un message `WARN`. Une route obligatoire en échec fait toujours échouer le `/connect`, comme avant. Cela s'applique à CIBA, au callback Authorization Code et au refresh.
- **`controller/sendGW/APITokenFilter.java`** : un appel `/send` vers une route sans jeton est refusé avec `No token available for backend <id> in this session.`, au lieu d'une erreur 500.

## 6. Certificat `.p12` et `client_id` dédiés par route

**Besoin :** le token exchange DMP doit utiliser un `.p12` autorisé côté DMP, avec son propre `client_id`.

- `token-exchange-p12-file` + `token-exchange-p12-password` : certificat mTLS utilisé **uniquement pour le token exchange** de cette route.
- `token-exchange-client-id` : `client_id` envoyé pour ce token exchange.
- Le log `Init token exchange …` indique le `client_id` et le `.p12` dédié utilisés.

⚠️ **Limite :** les appels `/send/...` utilisent toujours le certificat **de la session** pour la connexion mTLS au backend.

Le mécanisme reste disponible, mais la route DMP ne l'utilise plus depuis le 26/11 (voir §10).

## 7. Traces de temps du `/connect`

Lignes `INFO` préfixées par `[connect timing]` :

```
[connect timing] CIBA OK : intervalle PSC = 5 s, 3 appel(s) /token, attente CIBA = 15437 ms (dernier appel /token = 267 ms)
[connect timing]   token exchange apipsc : OK en 343 ms
[connect timing]   token exchange dmp : OK en 329 ms
[connect timing]   token exchange desir : OK en 704 ms
[connect timing] client <client_id> : PSC token -> fin des token exchanges = 1382 ms | /connect total = 20692 ms (dont CIBA = 19310 ms)
```

| Fichier | Mesure |
|---|---|
| `service/PSCSessionService.java` | intervalle imposé par PSC, nombre d'appels `/token`, durée de l'attente CIBA, durée du dernier appel `/token` |
| `service/BackendAuthenticationService.java` | durée de chaque token exchange (OK / ÉCHEC) |
| `controller/SessionController.java` | jeton PSC → fin des token exchanges ; `/connect` total ; part CIBA |

Les traces ne couvrent que `/connect` (CIBA), pas `/callback` (Authorization Code). Voir aussi §9.

### Mesures obtenues (2ᵉ `/connect`)

| Étape | Durée |
|---|---|
| Préparation CIBA (config OpenID PSC + `.p12` + demande CIBA) | 3,9 s |
| Attente CIBA (réaction utilisateur + temps mort de 0 à 5 s) | 15,4 s |
| Token exchanges (3 routes, l'une après l'autre) | 1,4 s |

Pistes d'optimisation identifiées, **non implémentées** :
- token exchanges en parallèle (≈ 1,4 s → 0,7 s) ;
- configuration OpenID de PSC gardée en mémoire au lieu d'être retéléchargée à chaque `/connect` ;
- intervalle CIBA : fixé par PSC (5 s), non modifiable côté proxy.

## 8. Script de démarrage `start-proxy.ps1` (nouveau, non suivi par Git)

```powershell
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
java "-Dlogging.level.fr.gouv.ans=DEBUG" `
     "-Dstdout.encoding=UTF-8" "-Dstderr.encoding=UTF-8" `
     "-Dspring.config.location=file:config-prod/application-local.yml" `
     "-Djavax.net.ssl.trustStore=config-prod/truststore.p12" `
     "-Djavax.net.ssl.trustStorePassword=changeit" `
     "-Djavax.net.ssl.trustStoreType=PKCS12" `
     -jar target\psc-esante-proxy-example-0.0.3-SNAPSHOT.jar
```

L'encodage UTF-8 corrige l'affichage des accents (`├ëCHEC` → `ÉCHEC`).

## 9. Délai après validation e-CPS (`auth_time`)

**Besoin :** distinguer l'attente CIBA globale du délai ressenti **après** la validation sur l'e-CPS.

- **`service/PSCSession.java`** : nouvelle méthode `authTime()`. Elle lit le claim `auth_time` (instant de l'authentification de l'utilisateur, à la seconde) dans l'`id_token`, sinon dans l'access token. Elle renvoie un résultat vide si le claim est absent ou illisible.
- **`controller/SessionController.java`** : nouvelle ligne en fin de `/connect` :

```
[connect timing] validation e-CPS (auth_time PSC 10:22:41Z) -> fin des token exchanges ≈ 2312 ms (dont jeton PSC -> fin des token exchanges = 1388 ms ; précision ±1 s, horloges PSC/locale)
```

Précision : ±1 s, car `auth_time` est à la seconde et l'horloge de PSC n'est pas celle du poste. L'écart d'horloge PC / PSC a été mesuré à 0 s.

Mesures du 24/11 (3 tests) :

| Test | Attente CIBA | Token exchanges | Après validation |
|---|---|---|---|
| 11h00 | 10,8 s | 2,4 s | ≈ 3,6 s |
| 11h10 | 10,5 s | 1,4 s | ≈ 2,5 s |
| 11h22 | 10,2 s | 1,4 s | ≈ 2,3 s |

Nouveau test : `PSCSessionAuthTimeTest` (3 tests).

## 10. DMP : certificat et `client_id` de la session, token exchange obligatoire

Le client de la session (`ans-ssi-lps-edc-bas`, p12 `…LPS_SSI.p12`) est désormais autorisé sur l'API DMP.

Dans `application-local.yml`, route `dmp` :

- les métadonnées `token-exchange-p12-file`, `token-exchange-p12-password` et `token-exchange-client-id` sont **mises en commentaire**. Le token exchange DMP utilise donc le certificat et le `client_id` de la session ;
- `token-exchange-optional: "true"` est **mis en commentaire** : un échec du token exchange DMP fait de nouveau échouer le `/connect`.

Conséquence : le token exchange DMP et les appels `/send/dmp/...` utilisent le **même certificat**, ce qui lève la limite du §6.

Testé le 26/11 : `GET http://localhost:8080/send/dmp/patients` renvoie vers `https://api-lps.dev1.dmp.gouv.fr/si-dmp-server/v2/services/patients`. **OK.**

## 11. Cookie de session et en-têtes `X-Forwarded-*` non transmis aux API

**Symptôme :** une requête SOAP INSi envoyée à `/send/desir` échouait. La même requête envoyée directement à Ameli fonctionnait. Le service bus d'Ameli répondait :

```
OSB-382046: Failed to marshall the value of context variable "outbound" to XML: error: Unexpected element: CDATA
```

**Cause :** Spring Cloud Gateway transmettait au backend deux éléments que l'appel direct n'envoie pas :

- le cookie `SESSION` du proxy ;
- les en-têtes `Forwarded` et `X-Forwarded-For/Host/Proto/Port/Prefix`, ajoutés par défaut.

Les deux ont été retirés ensemble, donc on ne sait pas lequel gênait le service bus. Les en-têtes `X-Forwarded-*` sont les plus probables.

**Correction**, dans `spring.cloud.gateway`, appliquée à toutes les routes :

```yaml
default-filters:
  - RemoveRequestHeader=Cookie
x-forwarded:
  enabled: false
forwarded:
  enabled: false
```

C'est aussi une mesure de sécurité : une API tierce ne doit pas recevoir la clé de session du proxy.

Testé le 26/11 :

- `/send/desir` (INSi, `rechercherInsAvecTraitsIdentite`) : **OK** ;
- `/send/dmp/patients` : **OK**.

Pour INSi, le logiciel doit envoyer lui-même l'en-tête suivant (le proxy le transmet tel quel) :

```
Content-Type: application/soap+xml;charset=UTF-8;action="urn:ServiceIdentiteCertifiee:1.0.0:rechercherInsAvecTraitsIdentite"
```

## 12. Report dans la configuration Docker

Fichiers non suivis par Git : `config-prod/` est dans `.gitignore`.

- **`config-prod/application.yml`** :
  - reprend `application-local.yml` : routes `apipsc`, `dmp`, `desir`, filtres du §11 ;
  - client `ans-ssi-lps-edc-bas` au lieu de l'ancien `ans-odc-lps1-edc-bas`, conservé en commentaire ;
  - l'URL du mockservice Platines remplace `CHANGE_ME`.
- **`config-prod/certificates/`** (nouveau) : les 4 AC IGC-Santé (test et production) au format PEM `.crt`, exportées de `truststore.p12`. L'image Docker les importe au démarrage avec `USE_SYSTEM_CA_CERTS=1` (`docker-entrypoint.sh`, déjà existant). Il n'est donc **pas nécessaire de modifier le `Dockerfile`**.

Lancement, depuis la racine du projet :

```bash
docker run -p 8080:8080 \
  -v ./config-prod/application.yml:/usr/app/config/application.yml \
  -v ./src/test/resources/asip-p12-EL-TEST-ORG-AUTH_CLI-20250109-111705_LPS_SSI.p12:/usr/app/config/asip-p12-EL-TEST-ORG-AUTH_CLI-20250109-111705_LPS_SSI.p12 \
  -v ./config-prod/certificates:/certificates -e USE_SYSTEM_CA_CERTS=1 \
  ans.gouv.fr/psc-edc-proxy-esante
```

⚠️ **Non testé** (Docker n'est pas installé sur ce poste). Points à vérifier :

- le `Dockerfile` construit avec `mvn clean package`, **sans** `-Dlicense.skip=true`. La vérification des en-têtes de licence échouera tant qu'ils ne sont pas corrigés ;
- l'image utilise Java 21 (`java.version` du `pom.xml`), alors que les tests locaux tournent sous JDK 24.

## 13. Nouvelle route `GET /userinfo`

**Besoin :** l'appli web POC (`../lps-poc-web`) construit les assertions SAML INSi et DMP avec les données du professionnel (profession, spécialité, secteur, structure). Le proxy détient les jetons PSC mais ne les exposait pas.

- **`service/AuthorizationCodeFlowService.java`** : nouvelle méthode `fetchUserInfo(clientId, pscSession)`. Elle appelle l'endpoint userinfo des métadonnées PSC avec l'access token de la session, en mTLS avec le certificat du client (type `MTLS`). Elle accepte une réponse JSON ou `application/jwt`.
- **`controller/SessionController.java`** : route `GET /userinfo`, liée à la session (cookie `SESSION`), pour les sessions CIBA comme Authorization Code.
  - `200` : claims userinfo en JSON ;
  - `401` : session inconnue, ou jeton refusé par PSC (access token expiré : appeler `POST /refresh` puis réessayer, ce que fait l'appli) ;
  - `502` : autre erreur PSC.

Les jetons eux-mêmes ne sont pas exposés.

Nouveaux tests dans `AuthorizationCodeFlowTests` : claims renvoyés avec l'access token de la session, refus PSC → 401, session inconnue → 401.

## 14. Code à usage unique et authentification de l'application (JWT signé)

**Problème :** à la fin du flux Authorization Code, le proxy renvoyait `proxy_session_id` dans l'URL de retour. Cet identifiant vaut jeton au porteur (accès à `/send/...` pendant 4 h) et pouvait fuiter : historique, journaux, `Referer`. Le `state` OIDC n'était pas renvoyé.

**Nouveau mode**, activé par le paramètre `appId` de `/authorize` :

1. `/authorize?…&postAuthRedirect=…&appId=lps-poc-web` : application déclarée, sinon 400 ;
2. `/callback` redirige vers `postAuthRedirect?code=…&state=…` : code aléatoire de 256 bits, valable 30 s, à usage unique, lié à l'application ; le `state` reçu sur `/authorize` est renvoyé ;
3. l'application échange le code, de serveur à serveur :

```
POST /session/exchange   (application/x-www-form-urlencoded)
  code=…&client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer&client_assertion=<JWT>
200 {"proxy_session_id": "…", "session_state": "…", "national_id": "…"}
401 {"error": "invalid_client"}   400 {"error": "invalid_grant"}
```

L'application s'authentifie par un **JWT signé** (`private_key_jwt`, RFC 7523), ES256 ou RS256 :
- `iss` = `sub` = identifiant de l'application ;
- `aud` = `proxy-auth.audience` ;
- durée de vie de 5 min au plus ;
- `jti` à usage unique (anti-rejeu).

La signature est vérifiée avec la clé publique PEM déclarée dans la configuration.

L'identifiant de session reste la clé de la session entre l'application et le proxy (cookie `proxy_session_id` sur `/userinfo`, `/send/...`, `/disconnect`) : seule sa remise change.

Fichiers :
- `config/ApplicationsConfiguration.java` (nouveau) : section `proxy-auth` ;
- `service/AppAuthenticationService.java` (nouveau) : vérification du JWT ;
- `service/ExchangeCodeService.java` (nouveau) : codes à usage unique, en mémoire ;
- `controller/SessionController.java` : paramètre `appId` de `/authorize`, retour par code sur `/callback`, route `POST /session/exchange` ;
- `controller/SessionAttributes.java` : `APP_ID`, `STATE`.

Configuration (`application-local.yml`, `application.yml`) :

```yaml
proxy-auth:
  audience: psc-edc-proxy
  code-ttl-seconds: 30
  allow-session-id-in-redirect: false   # refuse l'ancien retour sans appId
  applications:
    lps-poc-web:
      public-key-file: "../lps-poc-web/config/app-key.pub.pem"   # Docker : /usr/app/config/lps-poc-web.pub.pem
```

Sans section `proxy-auth`, le comportement historique est conservé (`allow-session-id-in-redirect` vaut `true` par défaut).

Tests :
- `AuthorizationCodeFlowTests` (+4) : code et `state` renvoyés, échange puis usage unique, mauvaise audience ou signature altérée → 401, `jti` rejoué → 401, `appId` inconnu → 400 ;
- `ExchangeCodeServiceTest` (2) : expiration, lien avec l'application.

**Authentification sur chaque appel** (filtre `controller/AppAssertionFilter.java`, nouveau) : pour une session ouverte avec `appId`, les appels `/send/**`, `/userinfo`, `/refresh` et `/disconnect` doivent porter l'en-tête `Client-Assertion: <JWT>`. Ce JWT est signé par la même application, et son `jti` ne sert qu'une fois : un JWT neuf par appel.

- Sans en-tête, ou avec un JWT invalide, rejoué ou émis par une autre application : réponse 401 `invalid_client`, et rien n'est transmis à l'API.
- L'en-tête est retiré avant la transmission au DMP ou à DESIR.
- L'identifiant de session seul ne suffit donc plus.
- Les sessions CIBA (`/connect`) et Authorization Code sans `appId` ne sont pas concernées.

Tests (`AuthorizationCodeFlowTests`, +2) :
- appel `/send` sans JWT refusé et non transmis ;
- appel avec JWT transmis sans l'en-tête ;
- JWT rejoué refusé ;
- `/userinfo` et `/disconnect` protégés ;
- session sans `appId` inchangée.

Clé de test : `src/test/resources/test-app-key.*.pem` (tests uniquement). Interopérabilité vérifiée : un JWT signé par l'appli Node.js est accepté par le proxy.

Docker : monter la clé publique de l'appli, par exemple `-v ../lps-poc-web/config/app-key.pub.pem:/usr/app/config/lps-poc-web.pub.pem`.

---

## Tests

Nouveaux tests unitaires (`src/test/java/fr/gouv/ans/psc/example/esante/proxy/service/`) :

| Test | Vérifie |
|---|---|
| `BackendTest` (8 tests) | valeurs par défaut (comportement historique), `scope`, `subject_issuer` vide, `subject_token_type`, route optionnelle, `.p12` / `client_id` dédiés, erreurs de configuration, conservation d'une valeur `""` lue depuis le YAML |
| `BackendAuthenticationServiceTest` (2 tests) | une route optionnelle en échec est ignorée ; une route obligatoire en échec bloque toujours |
| `PSCSessionAuthTimeTest` (3 tests) | lecture de `auth_time` (id_token, access token, absent) |
| `AuthorizationCodeFlowTests` (+3 tests) | route `/userinfo` (§13) |
| `AuthorizationCodeFlowTests` (+6 tests), `ExchangeCodeServiceTest` (2 tests) | code à usage unique, JWT signé à l'échange et sur chaque appel (§14) |

Résultat : **93 tests OK**.

Points d'attention :
- `TraceTest` est **instable** : un test différent échoue parfois puis passe au second essai, y compris sans mes modifications. Build lancé avec `-Dsurefire.rerunFailingTestsCount=2`.
- La vérification des en-têtes de licence (`license-maven-plugin`) échouait **déjà** sur de nombreux fichiers (`pom.xml`, `Dockerfile`, `README.md`, `SessionController.java`…). Build lancé avec `-Dlicense.skip=true`. À corriger avant une release (`mvn license:format`).
- Mockito ne fonctionne pas sous Java 24 avec la version actuelle de ByteBuddy : les nouveaux tests utilisent de vrais objets.

Commande de build utilisée :

```powershell
mvn -B package "-Dlicense.skip=true" "-Dsurefire.rerunFailingTestsCount=2"
```

## Reste à faire

- [x] Tester les appels `/send/dmp/...` et `/send/desir/...` (§10, §11).
- [x] ~~Étendre le certificat dédié aux appels `/send/dmp`~~ : sans objet, le DMP accepte le certificat de la session (§10).
- [x] Reporter routes et truststore dans la configuration Docker (§12).
- [ ] Tester l'image Docker (§12).
- [ ] Vérifier l'empreinte de l'AC racine IGC-Santé de production.
- [x] Retirer `token-exchange-optional` du DMP (§10).
- [ ] Ajouter les traces de temps sur `/callback` (Authorization Code).
- [ ] Tester `/userinfo` contre PSC (format de la réponse, mTLS) (§13).
- [x] Remplacer `proxy_session_id` dans l'URL de retour par un code à usage unique, échangé par l'appli authentifiée (§14).
- [x] Exiger l'authentification de l'application sur chaque appel (`/userinfo`, `/send/...`) (§14).
- [ ] Étendre l'authentification de l'application aux sessions CIBA (`/connect` avec `appId`), si besoin.
- [ ] Corriger les en-têtes de licence, puis commiter.
