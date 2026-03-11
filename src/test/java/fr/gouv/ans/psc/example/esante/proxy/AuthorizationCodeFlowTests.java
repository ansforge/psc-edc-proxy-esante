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
