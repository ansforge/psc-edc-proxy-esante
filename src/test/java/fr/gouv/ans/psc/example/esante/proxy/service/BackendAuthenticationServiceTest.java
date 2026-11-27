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

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import fr.gouv.ans.psc.example.esante.proxy.config.BackendAuthenticationConfig;
import fr.gouv.ans.psc.example.esante.proxy.config.PSCConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Comportement du /connect quand le token exchange d'un backend échoue.
 */
class BackendAuthenticationServiceTest {
  /** Port fermé : l'appel au token exchange échoue avec une TechnicalFailure. */
  private static final String UNREACHABLE = "http://127.0.0.1:1/token";
  private static final String CLIENT_ID = "client-test";

  private BackendAuthenticationService serviceWith(Backend... backends) throws Exception {
    PSCConfiguration pscCfg =
        new PSCConfiguration(
            "http://127.0.0.1:1/discovery",
            Map.of(CLIENT_ID, new Credential(Credential.CredentialType.SECRET, "secret", null)));
    return new BackendAuthenticationService(pscCfg, new BackendAuthenticationConfig(List.of(backends)));
  }

  private static PSCSession session() {
    return new PSCSession("psc-access-token", 300, "refresh", 600, "Bearer", null, "openid", "state");
  }

  @Test
  void failingOptionalBackendIsSkipped() throws Exception {
    BackendAuthenticationService service =
        serviceWith(
            new Backend(
                "dmp",
                Map.of("token-exchange-endpoint", UNREACHABLE, "token-exchange-optional", "true")));
    BackendAuthentication auth = service.authenticate(session(), CLIENT_ID);
    assertNull(auth.findBackendToken("dmp"));
  }

  @Test
  void failingMandatoryBackendStillFailsConnect() throws Exception {
    BackendAuthenticationService service =
        serviceWith(new Backend("apipsc", Map.of("token-exchange-endpoint", UNREACHABLE)));
    assertThrows(TechnicalFailure.class, () -> service.authenticate(session(), CLIENT_ID));
  }
}
