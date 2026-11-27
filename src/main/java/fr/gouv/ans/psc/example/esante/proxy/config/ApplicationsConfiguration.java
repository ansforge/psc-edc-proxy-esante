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
package fr.gouv.ans.psc.example.esante.proxy.config;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Applications (logiciels) autorisées à échanger un code à usage unique contre l'identifiant de
 * session du proxy, en s'authentifiant par un JWT signé (<code>private_key_jwt</code>, RFC 7523).
 *
 * <pre>
 * proxy-auth:
 *   audience: psc-edc-proxy            # valeur attendue dans le claim aud du JWT
 *   code-ttl-seconds: 30               # durée de vie du code à usage unique
 *   allow-session-id-in-redirect: true # ancien mode : proxy_session_id dans l'URL de retour
 *   applications:
 *     lps-poc-web:                     # identifiant de l'application = iss et sub du JWT
 *       public-key-file: config-prod/lps-poc-web.pub.pem   # clé publique PEM (EC P-256 ou RSA)
 * </pre>
 *
 * @param audience audience attendue dans les JWT (défaut : psc-edc-proxy)
 * @param codeTtlSeconds durée de vie du code (défaut : 30 s)
 * @param allowSessionIdInRedirect autorise l'ancien mode sans code (défaut : true, compatibilité)
 * @param applications applications déclarées, par identifiant
 */
@ConfigurationProperties("proxy-auth")
public record ApplicationsConfiguration(
    String audience,
    Integer codeTtlSeconds,
    Boolean allowSessionIdInRedirect,
    Map<String, Application> applications) {

  public static final String DEFAULT_AUDIENCE = "psc-edc-proxy";

  /**
   * Application déclarée.
   *
   * @param publicKeyFile chemin du fichier PEM de la clé publique
   * @param publicKey clé publique PEM en ligne (alternative au fichier)
   */
  public record Application(String publicKeyFile, String publicKey) {}

  public String audienceOrDefault() {
    return audience == null || audience.isBlank() ? DEFAULT_AUDIENCE : audience;
  }

  public int codeTtlSecondsOrDefault() {
    return codeTtlSeconds == null ? 30 : codeTtlSeconds;
  }

  public boolean sessionIdInRedirectAllowed() {
    return allowSessionIdInRedirect == null || allowSessionIdInRedirect;
  }

  public Map<String, Application> applicationsOrEmpty() {
    return applications == null ? Map.of() : applications;
  }
}
