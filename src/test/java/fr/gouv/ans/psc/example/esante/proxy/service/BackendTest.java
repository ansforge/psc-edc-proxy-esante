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
package fr.gouv.ans.psc.example.esante.proxy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nimbusds.oauth2.sdk.token.TokenTypeURI;
import fr.gouv.ans.psc.example.esante.proxy.config.InvalidConfigurationException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Paramètres de token exchange propres à chaque route.
 */
class BackendTest {
  private static final String ENDPOINT = "https://idp.example/token";

  @Test
  void defaultsKeepHistoricalBehavior() {
    Backend b = new Backend("apipsc", Map.of("token-exchange-endpoint", ENDPOINT));
    assertEquals(Optional.of("psc"), b.exchangeSubjectIssuer());
    assertEquals(Optional.empty(), b.exchangeScope());
  }

  @Test
  void scopeAndEmptySubjectIssuerAreHonored() {
    Backend b =
        new Backend(
            "dmp",
            Map.of(
                "token-exchange-endpoint", ENDPOINT,
                "token-exchange-scope", "API_LPS_DMP",
                "token-exchange-subject-issuer", ""));
    assertEquals(Optional.of("API_LPS_DMP"), b.exchangeScope());
    assertEquals(Optional.empty(), b.exchangeSubjectIssuer());
  }

  @Test
  void exchangeIsMandatoryUnlessFlaggedOptional() {
    assertFalse(new Backend("apipsc", Map.of("token-exchange-endpoint", ENDPOINT)).exchangeOptional());
    assertTrue(
        new Backend(
                "dmp",
                Map.of("token-exchange-endpoint", ENDPOINT, "token-exchange-optional", "true"))
            .exchangeOptional());
  }

  @Test
  void subjectTokenTypeDefaultsToAccessTokenAndIsConfigurable() {
    assertEquals(
        TokenTypeURI.ACCESS_TOKEN,
        new Backend("apipsc", Map.of("token-exchange-endpoint", ENDPOINT)).exchangeSubjectTokenType());
    assertEquals(
        TokenTypeURI.JWT,
        new Backend(
                "desir",
                Map.of(
                    "token-exchange-endpoint", ENDPOINT,
                    "token-exchange-subject-token-type", "urn:ietf:params:oauth:token-type:jwt"))
            .exchangeSubjectTokenType());
  }

  @Test
  void dedicatedExchangeCredentialAndClientIdAreOptional() {
    Backend shared = new Backend("apipsc", Map.of("token-exchange-endpoint", ENDPOINT));
    assertEquals(Optional.empty(), shared.exchangeCredential());
    assertEquals(Optional.empty(), shared.exchangeClientId());

    Backend dedicated =
        new Backend(
            "dmp",
            Map.of(
                "token-exchange-endpoint", ENDPOINT,
                "token-exchange-p12-file", "dmp.p12",
                "token-exchange-p12-password", "pwd",
                "token-exchange-client-id", "client-dmp"));
    assertEquals(
        Optional.of(new Credential(Credential.CredentialType.MTLS, "pwd", "dmp.p12")),
        dedicated.exchangeCredential());
    assertEquals(Optional.of("client-dmp"), dedicated.exchangeClientId());
  }

  @Test
  void dedicatedP12WithoutPasswordIsAConfigurationError() {
    assertThrows(
        InvalidConfigurationException.class,
        () ->
            new Backend(
                "dmp",
                Map.of("token-exchange-endpoint", ENDPOINT, "token-exchange-p12-file", "dmp.p12")));
  }

  @Test
  void missingEndpointIsAConfigurationError() {
    assertThrows(
        InvalidConfigurationException.class,
        () -> new Backend("broken", Map.of("token-exchange-scope", "all")));
  }

  /** Vérifie qu'une valeur vide dans la configuration Spring est bien conservée au binding. */
  @Test
  void emptySubjectIssuerSurvivesSpringBinding() {
    MapConfigurationPropertySource src =
        new MapConfigurationPropertySource(
            Map.of(
                "routes[0].id", "desir",
                "routes[0].metadata.token-exchange-endpoint", ENDPOINT,
                "routes[0].metadata.token-exchange-scope", "all",
                "routes[0].metadata.token-exchange-subject-issuer", ""));
    List<Backend> routes =
        new Binder(src).bind("routes", Bindable.listOf(Backend.class)).get();
    assertEquals(Optional.of("all"), routes.get(0).exchangeScope());
    assertEquals(Optional.empty(), routes.get(0).exchangeSubjectIssuer());
  }
}
