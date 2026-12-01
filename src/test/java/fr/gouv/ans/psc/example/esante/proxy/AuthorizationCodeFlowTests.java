/*
 * The MIT License
 * Copyright © 2024-2026 Agence du Numérique en Santé (ANS)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package fr.gouv.ans.psc.example.esante.proxy;

import com.github.tomakehurst.wiremock.client.BasicCredentials;
import com.github.tomakehurst.wiremock.client.WireMock;
import fr.gouv.ans.psc.example.esante.proxy.model.ErrorDescriptor;
import fr.gouv.ans.psc.example.esante.proxy.model.Session;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;

/**
 * Tests d'intégration pour le flux Authorization Code (et refresh token).
 *
 * @author edegenetais
 */
@SpringBootTest(classes = {EsanteProxyApplication.class})
@AutoConfigureWebTestClient(timeout = "PT30S")
public class AuthorizationCodeFlowTests extends AbstractProxyIntegrationTest {

  private static final String AUTH_CODE = "my-test-authorization-code";
  private static final String REDIRECT_URI = "http://localhost/callback";

  private static final String TOKEN_RESPONSE =
      "{\"access_token\": \""
          + AbstractProxyIntegrationTest.TEST_ACCESS_TOKEN
          + "\",\"expires_in\": 120,\"refresh_token\": \""
          + AbstractProxyIntegrationTest.REFRESH_TOKEN
          + "\",\"refresh_expires_in\": 350,\"token_type\":\"Bearer\",\"id_token\":\""
          + AbstractProxyIntegrationTest.TEST_ID_TOKEN
          + "\",\"scope\": \"openid scope_all\",\"session_state\": \"session-state-256-xxx\"}";

  @BeforeEach
  public void setupAuthCodeTokenStubs() {
    pscMock.stubFor(
        WireMock.post(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("authorization_code"))
            .willReturn(WireMock.okJson(TOKEN_RESPONSE)));

    pscMock.stubFor(
        WireMock.post(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("refresh_token"))
            .willReturn(WireMock.okJson(TOKEN_RESPONSE)));
  }

  /**
   * Appelle /authorize pour initialiser le contexte de session, et retourne le cookie de session.
   * Simule l'étape initiale du flux Authorization Code avant le callback PSC.
   */
  private String authorizeAndGetSessionCookie(String clientId, String redirectUri) {
    ResponseCookie cookie =
        testClient
            .get()
            .uri(
                b ->
                    b.path("/authorize")
                        .queryParam("clientId", clientId)
                        .queryParam("redirectUri", redirectUri)
                        .queryParam("state", "test-state")
                        .queryParam("nonce", "test-nonce")
                        .build())
            .exchange()
            .expectStatus()
            .isFound()
            .returnResult(Void.class)
            .getResponseCookies()
            .getFirst(SESSION_COOKIE_NAME);
    Assertions.assertNotNull(cookie, "Le cookie de session doit être présent après /authorize");
    return cookie.getValue();
  }

  // --- /authorize ---

  @Test
  public void authorizeRedirectsToPSCAuthorizationEndpoint() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", TEST_CLIENT_ID)
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "my-state")
                    .queryParam("nonce", "my-nonce")
                    .build())
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        // authorization_endpoint dans mock_discovery_response.json
        .valueMatches("Location", "https://wallet\\.bas\\.psc\\.esante\\.gouv\\.fr/auth.*");
  }

  @Test
  public void authorizeWithPromptLoginForwardsPromptToPSC() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", TEST_CLIENT_ID)
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "my-state")
                    .queryParam("nonce", "my-nonce")
                    .queryParam("prompt", "login")
                    .build())
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        .valueMatches("Location", "https://wallet\\.bas\\.psc\\.esante\\.gouv\\.fr/auth.*[?&]prompt=login(&.*)?$");
  }

  @Test
  public void authorizeWithoutPromptDoesNotForcePrompt() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", TEST_CLIENT_ID)
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "my-state")
                    .queryParam("nonce", "my-nonce")
                    .build())
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        .value("Location", location -> Assertions.assertFalse(location.contains("prompt="), location));
  }

  @Test
  public void authorizeWithUnsupportedPromptGives400() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", TEST_CLIENT_ID)
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "my-state")
                    .queryParam("nonce", "my-nonce")
                    .queryParam("prompt", "none")
                    .build())
        .exchange()
        .expectStatus()
        .isBadRequest();
  }

  @Test
  public void authorizeWithUnknownClientIdGives404() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", "unknown-client")
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "my-state")
                    .queryParam("nonce", "my-nonce")
                    .build())
        .exchange()
        .expectStatus()
        .isNotFound();
  }

  @Test
  public void authorizeWithUnknownClientIdGivesExpectedErrorPayload() {
    final String unknownClientId = "unknown-client";
    ErrorDescriptor payload =
        testClient
            .get()
            .uri(
                b ->
                    b.path("/authorize")
                        .queryParam("clientId", unknownClientId)
                        .queryParam("redirectUri", REDIRECT_URI)
                        .queryParam("state", "my-state")
                        .queryParam("nonce", "my-nonce")
                        .build())
            .exchange()
            .expectBody(ErrorDescriptor.class)
            .returnResult()
            .getResponseBody();

    Assertions.assertNotNull(payload);
    Assertions.assertEquals("404", payload.code());
  }

  // --- /callback ---

  @Test
  public void callbackExchangesCodeAndCreatesSession() {
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);

    EntityExchangeResult<Session> result =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, sessionCookie)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Session.class)
            .returnResult();

    Session session = result.getResponseBody();
    Assertions.assertNotNull(session);
    Assertions.assertFalse(session.proxySessionId().isBlank(), "Session Id must not be empty.");
    // Le cookie de session a été établi lors de /authorize ; /callback réutilise la même session
    Assertions.assertEquals(
        sessionCookie,
        session.proxySessionId(),
        "Session object id and cookie value should match.");

    pscMock.verify(
        1,
        WireMock.postRequestedFor(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("authorization_code"))
            .withFormParam("code", WireMock.equalTo(AUTH_CODE)));

    killSession(testClient, session.proxySessionId());
  }

  /**
   * Nouvelle connexion depuis un navigateur dont la session est déjà authentifiée (changement
   * d'utilisateur) : le proxy ne réutilise pas cette session, que d'autres postes peuvent encore utiliser.
   */
  @Test
  public void authorizeWithAuthenticatedSessionStartsNewSession() {
    String premiere = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);
    testClient
        .get()
        .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
        .cookie(SESSION_COOKIE_NAME, premiere)
        .exchange()
        .expectStatus()
        .isOk();

    // Même navigateur, nouvelle connexion : le cookie est expiré et le navigateur renvoyé sur /authorize
    org.springframework.test.web.reactive.server.FluxExchangeResult<Void> relance =
        testClient
            .get()
            .uri(
                b ->
                    b.path("/authorize")
                        .queryParam("clientId", TEST_CLIENT_ID)
                        .queryParam("redirectUri", REDIRECT_URI)
                        .queryParam("state", "state-b")
                        .queryParam("nonce", "nonce-b")
                        .queryParam("prompt", "login")
                        .build())
            .cookie(SESSION_COOKIE_NAME, premiere)
            .exchange()
            .expectStatus()
            .isFound()
            .expectHeader()
            .valueMatches("Location", "^/authorize\\?.*prompt=login.*")
            .returnResult(Void.class);
    ResponseCookie expire = relance.getResponseCookies().getFirst(SESSION_COOKIE_NAME);
    Assertions.assertNotNull(expire, "le cookie de session doit être expiré");
    Assertions.assertEquals(0, expire.getMaxAge().getSeconds(), "cookie expiré (Max-Age=0)");

    // Le navigateur revient sans cookie : nouvelle session, distincte de la première
    String seconde = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);
    Assertions.assertNotEquals(premiere, seconde, "la nouvelle connexion a sa propre session");

    killSession(testClient, premiere);
  }

  @Test
  public void callbackExchangesTokensWithBackends() {
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);

    EntityExchangeResult<Session> result =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, sessionCookie)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Session.class)
            .returnResult();

    backend1IDP.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo(TOKEN_EXCHANGE_URI)));
    backend2IDP.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo(TOKEN_EXCHANGE_URI)));
    /*
     * L'IDP 3 est mutualisé avec le backend volontairement non-fonctionnel qui sert à tester
     * le retour d'erreur de connexion. Il est donc sollicité deux fois et non une comme les autres.
     */
    backend3IDP.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo(TOKEN_EXCHANGE_URI)));

    Session callbackSession = result.getResponseBody();
    Assertions.assertNotNull(callbackSession);
    killSession(testClient, callbackSession.proxySessionId());
  }

  @Test
  public void callbackWithoutSessionGives401() {
    testClient
        .get()
        .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  @Test
  public void callbackPscErrorGivesNoSession() {
    pscMock.stubFor(
        WireMock.post(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("authorization_code"))
            .willReturn(WireMock.unauthorized()));

    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);

    testClient
        .get()
        .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
        .cookie(SESSION_COOKIE_NAME, sessionCookie)
        .exchange()
        .expectStatus()
        .isEqualTo(401);
    // Spring envoie un cookie de clearing (valeur vide) lors de l'invalidation de session —
    // on vérifie que la session n'est plus utilisable plutôt que l'absence du cookie
    testClient
        .post()
        .uri(b -> b.path("/refresh").build())
        .cookie(SESSION_COOKIE_NAME, sessionCookie)
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  // --- /refresh ---

  @Test
  public void refreshWithValidSessionReturnsSession() {
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);

    EntityExchangeResult<Session> callbackResult =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, sessionCookie)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Session.class)
            .returnResult();

    // Le cookie de session est celui établi lors de /authorize
    testClient
        .post()
        .uri(b -> b.path("/refresh").build())
        .cookie(SESSION_COOKIE_NAME, sessionCookie)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(Session.class)
        .value(
            s -> {
              Assertions.assertNotNull(s);
              Assertions.assertEquals(sessionCookie, s.proxySessionId());
            });

    pscMock.verify(
        1,
        WireMock.postRequestedFor(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("refresh_token"))
            .withFormParam("refresh_token", WireMock.equalTo(REFRESH_TOKEN)));

    killSession(testClient, sessionCookie);
  }

  @Test
  public void refreshWithoutSessionGives401() {
    testClient
        .post()
        .uri(b -> b.path("/refresh").build())
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  // --- authentification client ---

  @Test
  public void callbackSendsClientSecretAsBasicAuth() {
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);

    EntityExchangeResult<Session> result =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, sessionCookie)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Session.class)
            .returnResult();

    pscMock.verify(
        1,
        WireMock.postRequestedFor(
                WireMock.urlEqualTo(
                    "/auth/realms/esante-wallet/protocol/openid-connect/token"))
            .withFormParam("grant_type", WireMock.equalTo("authorization_code"))
            .withBasicAuth(new BasicCredentials(TEST_CLIENT_ID, TEST_CLIENT_SECRET)));

    Session callbackSession = result.getResponseBody();
    Assertions.assertNotNull(callbackSession);
    killSession(testClient, callbackSession.proxySessionId());
  }

  @Test
  public void callbackWithCertReturnsSession() {
    String sessionCookie = authorizeAndGetSessionCookie("client-with-cert", REDIRECT_URI);

    Session session =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, sessionCookie)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Session.class)
            .returnResult()
            .getResponseBody();

    Assertions.assertNotNull(session);
    Assertions.assertFalse(session.proxySessionId().isBlank(), "Session Id must not be empty.");

    killSession(testClient, session.proxySessionId());
  }

  // --- /userinfo ---

  private static final String USERINFO_PATH =
      "/auth/realms/esante-wallet/protocol/openid-connect/userinfo";

  private Session callbackSession() {
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);
    return testClient
        .get()
        .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
        .cookie(SESSION_COOKIE_NAME, sessionCookie)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(Session.class)
        .returnResult()
        .getResponseBody();
  }

  @Test
  public void userinfoReturnsPSCClaimsWithSessionAccessToken() {
    pscMock.stubFor(
        WireMock.get(WireMock.urlEqualTo(USERINFO_PATH))
            .willReturn(
                WireMock.okJson(
                    "{\"sub\":\"f:550dc1c8:899700506928\",\"SubjectNameID\":\"899700506928\","
                        + "\"family_name\":\"DOC\",\"SubjectRefPro\":{\"exercices\":[]}}")));
    Session session = callbackSession();

    testClient
        .get()
        .uri("/userinfo")
        .cookie(SESSION_COOKIE_NAME, session.proxySessionId())
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.SubjectNameID").isEqualTo("899700506928")
        .jsonPath("$.SubjectRefPro.exercices").isArray();

    pscMock.verify(
        WireMock.getRequestedFor(WireMock.urlEqualTo(USERINFO_PATH))
            .withHeader(
                "Authorization",
                WireMock.equalTo("Bearer " + AbstractProxyIntegrationTest.TEST_ACCESS_TOKEN)));
    killSession(testClient, session.proxySessionId());
  }

  @Test
  public void userinfoRefusedByPSCGives401() {
    pscMock.stubFor(
        WireMock.get(WireMock.urlEqualTo(USERINFO_PATH))
            .willReturn(WireMock.unauthorized()));
    Session session = callbackSession();

    testClient
        .get()
        .uri("/userinfo")
        .cookie(SESSION_COOKIE_NAME, session.proxySessionId())
        .exchange()
        .expectStatus()
        .isUnauthorized();
    killSession(testClient, session.proxySessionId());
  }

  @Test
  public void userinfoWithBogusSessionGives401() {
    testClient
        .get()
        .uri("/userinfo")
        .cookie(SESSION_COOKIE_NAME, "this_is_bogus")
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  // --- Code à usage unique et authentification de l'application (JWT signé, RFC 7523) ---

  private static final String APP_ID = "test-app";
  private static final String POST_AUTH = "http://localhost:3000/auth/psc-retour";

  private static java.security.interfaces.ECPrivateKey testAppKey() throws Exception {
    String pem =
        java.nio.file.Files.readString(java.nio.file.Path.of("src/test/resources/test-app-key.pk8.pem"));
    byte[] der =
        java.util.Base64.getMimeDecoder()
            .decode(pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", ""));
    return (java.security.interfaces.ECPrivateKey)
        java.security.KeyFactory.getInstance("EC")
            .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(der));
  }

  private static String clientAssertion(String aud, String jti) throws Exception {
    java.util.Date now = new java.util.Date();
    com.nimbusds.jwt.SignedJWT jwt =
        new com.nimbusds.jwt.SignedJWT(
            new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.ES256),
            new com.nimbusds.jwt.JWTClaimsSet.Builder()
                .issuer(APP_ID)
                .subject(APP_ID)
                .audience(aud)
                .issueTime(now)
                .expirationTime(new java.util.Date(now.getTime() + 60_000))
                .jwtID(jti)
                .build());
    jwt.sign(new com.nimbusds.jose.crypto.ECDSASigner(testAppKey()));
    return jwt.serialize();
  }

  /** /authorize en mode application puis /callback : retourne [code, state, cookie de session]. */
  private String[] codeFlow() {
    ResponseCookie cookie =
        testClient
            .get()
            .uri(
                b ->
                    b.path("/authorize")
                        .queryParam("clientId", TEST_CLIENT_ID)
                        .queryParam("redirectUri", REDIRECT_URI)
                        .queryParam("state", "etat-123")
                        .queryParam("nonce", "test-nonce")
                        .queryParam("postAuthRedirect", POST_AUTH)
                        .queryParam("appId", APP_ID)
                        .build())
            .exchange()
            .expectStatus()
            .isFound()
            .returnResult(Void.class)
            .getResponseCookies()
            .getFirst(SESSION_COOKIE_NAME);
    Assertions.assertNotNull(cookie);
    java.net.URI location =
        testClient
            .get()
            .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
            .cookie(SESSION_COOKIE_NAME, cookie.getValue())
            .exchange()
            .expectStatus()
            .isFound()
            .returnResult(Void.class)
            .getResponseHeaders()
            .getLocation();
    Assertions.assertNotNull(location);
    Assertions.assertTrue(location.toString().startsWith(POST_AUTH + "?"), location.toString());
    Assertions.assertFalse(
        location.getQuery().contains("proxy_session_id"), "l'identifiant de session ne doit plus figurer dans l'URL");
    var params =
        org.springframework.web.util.UriComponentsBuilder.fromUri(location).build().getQueryParams();
    return new String[] {params.getFirst("code"), params.getFirst("state"), cookie.getValue()};
  }

  private org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec exchangeCode(
      String code, String assertion) {
    return testClient
        .post()
        .uri("/session/exchange")
        .contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED)
        .body(
            org.springframework.web.reactive.function.BodyInserters.fromFormData("code", code)
                .with("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer")
                .with("client_assertion", assertion))
        .exchange();
  }

  @Test
  public void codeFlowReturnsSingleUseCodeAndStateExchangedForSessionId() throws Exception {
    String[] r = codeFlow();
    Assertions.assertNotNull(r[0], "code présent");
    Assertions.assertEquals("etat-123", r[1], "state renvoyé à l'application");

    exchangeCode(r[0], clientAssertion("psc-edc-proxy", java.util.UUID.randomUUID().toString()))
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.proxy_session_id").isEqualTo(r[2])
        .jsonPath("$.session_state").isEqualTo("session-state-256-xxx");

    // Usage unique
    exchangeCode(r[0], clientAssertion("psc-edc-proxy", java.util.UUID.randomUUID().toString()))
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.error").isEqualTo("invalid_grant");
    killAppSession(r[2]);
  }

  @Test
  public void exchangeRefusedWithoutValidAppAuthentication() throws Exception {
    String[] r = codeFlow();
    // Mauvaise audience
    exchangeCode(r[0], clientAssertion("autre-audience", java.util.UUID.randomUUID().toString()))
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.error").isEqualTo("invalid_client");
    // JWT non signé par la clé de l'application (signature altérée)
    String jwt = clientAssertion("psc-edc-proxy", java.util.UUID.randomUUID().toString());
    String altere = jwt.substring(0, jwt.length() - 4) + (jwt.endsWith("AAAA") ? "BBBB" : "AAAA");
    exchangeCode(r[0], altere).expectStatus().isUnauthorized();
    // Le code, non consommé par ces échecs, reste échangeable par l'application authentifiée
    exchangeCode(r[0], clientAssertion("psc-edc-proxy", java.util.UUID.randomUUID().toString()))
        .expectStatus()
        .isOk();
    killAppSession(r[2]);
  }

  @Test
  public void replayedClientAssertionIsRefused() throws Exception {
    String jti = java.util.UUID.randomUUID().toString();
    String[] r1 = codeFlow();
    exchangeCode(r1[0], clientAssertion("psc-edc-proxy", jti)).expectStatus().isOk();
    String[] r2 = codeFlow();
    exchangeCode(r2[0], clientAssertion("psc-edc-proxy", jti))
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.error_description").value(d -> Assertions.assertTrue(d.toString().contains("rejoué")));
    killAppSession(r1[2]);
    killAppSession(r2[2]);
  }

  private static String nouveauJwt() throws Exception {
    return clientAssertion("psc-edc-proxy", java.util.UUID.randomUUID().toString());
  }

  /** Fin d'une session ouverte par l'application : /disconnect exige aussi le JWT. */
  private void killAppSession(String sessionId) throws Exception {
    testClient
        .delete()
        .uri("/disconnect")
        .cookie(SESSION_COOKIE_NAME, sessionId)
        .header(AppAssertionFilterHeader.NOM, nouveauJwt())
        .exchange();
  }

  /** Nom de l'en-tête (évite une dépendance de test sur la classe du contrôleur). */
  private static final class AppAssertionFilterHeader {
    static final String NOM = "Client-Assertion";
  }

  @Test
  public void appSessionRequiresSignedJwtOnEverySendCall() throws Exception {
    String[] r = codeFlow();
    exchangeCode(r[0], nouveauJwt()).expectStatus().isOk();
    String sessionId = r[2];
    backend1.stubFor(WireMock.get(WireMock.urlEqualTo("/rsc1")).willReturn(WireMock.okJson("{\"status\":\"OK\"}")));

    // Identifiant de session seul : refusé, rien n'est transmis à l'API
    testClient
        .get()
        .uri("/send/backend-1/rsc1")
        .cookie(SESSION_COOKIE_NAME, sessionId)
        .exchange()
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.error").isEqualTo("invalid_client");
    backend1.verify(WireMock.exactly(0), WireMock.getRequestedFor(WireMock.urlEqualTo("/rsc1")));

    // Avec le JWT signé de l'application : transmis, sans l'en-tête Client-Assertion
    String jwt = nouveauJwt();
    testClient
        .get()
        .uri("/send/backend-1/rsc1")
        .cookie(SESSION_COOKIE_NAME, sessionId)
        .header(AppAssertionFilterHeader.NOM, jwt)
        .exchange()
        .expectStatus()
        .isOk();
    backend1.verify(
        WireMock.exactly(1),
        WireMock.getRequestedFor(WireMock.urlEqualTo("/rsc1")).withoutHeader(AppAssertionFilterHeader.NOM));

    // Le même JWT rejoué : refusé
    testClient
        .get()
        .uri("/send/backend-1/rsc1")
        .cookie(SESSION_COOKIE_NAME, sessionId)
        .header(AppAssertionFilterHeader.NOM, jwt)
        .exchange()
        .expectStatus()
        .isUnauthorized();

    // /userinfo aussi protégé
    testClient.get().uri("/userinfo").cookie(SESSION_COOKIE_NAME, sessionId).exchange().expectStatus().isUnauthorized();

    // /disconnect sans JWT : refusé, la session reste valide
    testClient.delete().uri("/disconnect").cookie(SESSION_COOKIE_NAME, sessionId).exchange().expectStatus().isUnauthorized();
    testClient
        .get()
        .uri("/send/backend-1/rsc1")
        .cookie(SESSION_COOKIE_NAME, sessionId)
        .header(AppAssertionFilterHeader.NOM, nouveauJwt())
        .exchange()
        .expectStatus()
        .isOk();
    killAppSession(sessionId);
  }

  @Test
  public void legacySessionsDoNotRequireJwt() {
    // Session sans appId (ancien mode) : comportement inchangé
    String sessionCookie = authorizeAndGetSessionCookie(TEST_CLIENT_ID, REDIRECT_URI);
    testClient
        .get()
        .uri(b -> b.path("/callback").queryParam("code", AUTH_CODE).build())
        .cookie(SESSION_COOKIE_NAME, sessionCookie)
        .exchange()
        .expectStatus()
        .isOk();
    backend1.stubFor(WireMock.get(WireMock.urlEqualTo("/rsc1")).willReturn(WireMock.okJson("{\"status\":\"OK\"}")));
    testClient.get().uri("/send/backend-1/rsc1").cookie(SESSION_COOKIE_NAME, sessionCookie).exchange().expectStatus().isOk();
    killSession(testClient, sessionCookie);
  }

  @Test
  public void authorizeWithUnknownAppIdGives400() {
    testClient
        .get()
        .uri(
            b ->
                b.path("/authorize")
                    .queryParam("clientId", TEST_CLIENT_ID)
                    .queryParam("redirectUri", REDIRECT_URI)
                    .queryParam("state", "s")
                    .queryParam("nonce", "n")
                    .queryParam("postAuthRedirect", POST_AUTH)
                    .queryParam("appId", "inconnue")
                    .build())
        .exchange()
        .expectStatus()
        .isBadRequest();
  }

  @Test
  public void refreshWithBogusSessionGives401() {
    testClient
        .post()
        .uri(b -> b.path("/refresh").build())
        .cookie(SESSION_COOKIE_NAME, "this_is_bogus")
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }
}
