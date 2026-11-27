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

import com.nimbusds.oauth2.sdk.ParseException;
import com.nimbusds.oauth2.sdk.token.TokenTypeURI;
import fr.gouv.ans.psc.example.esante.proxy.config.InvalidConfigurationException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Optional;
import org.slf4j.LoggerFactory;

/**
 * Backend (route) du proxy et paramètres de son token exchange, lus dans les métadonnées de la route.
 *
 * <ul>
 *   <li><code>token-exchange-endpoint</code> (obligatoire) : URL du token exchange.</li>
 *   <li><code>token-exchange-scope</code> (optionnel) : valeur du paramètre <code>scope</code>.</li>
 *   <li><code>token-exchange-subject-issuer</code> (optionnel) : valeur du paramètre
 *       <code>subject_issuer</code>. Absent : <code>psc</code> (comportement historique).
 *       Vide : paramètre non envoyé.</li>
 *   <li><code>token-exchange-subject-token-type</code> (optionnel) : URN du
 *       <code>subject_token_type</code>. Absent : <code>urn:ietf:params:oauth:token-type:access_token</code>.</li>
 *   <li><code>token-exchange-p12-file</code> / <code>token-exchange-p12-password</code> (optionnels) :
 *       certificat mTLS dédié au token exchange de ce backend, à la place de celui du client.</li>
 *   <li><code>token-exchange-client-id</code> (optionnel) : client_id dédié au token exchange
 *       de ce backend, à la place de celui de la session.</li>
 *   <li><code>token-exchange-optional</code> (optionnel, <code>false</code> par défaut) : si
 *       <code>true</code>, un échec du token exchange n'empêche pas le <code>/connect</code>.</li>
 * </ul>
 *
 * @author edegenetais
 */
public record Backend (String id,Map<String,String> metadata){
  private static final String TOKEN_EXCHANGE_ENDPOINT = "token-exchange-endpoint";
  private static final String TOKEN_EXCHANGE_SCOPE = "token-exchange-scope";
  private static final String TOKEN_EXCHANGE_SUBJECT_ISSUER = "token-exchange-subject-issuer";
  private static final String TOKEN_EXCHANGE_OPTIONAL = "token-exchange-optional";
  private static final String TOKEN_EXCHANGE_SUBJECT_TOKEN_TYPE = "token-exchange-subject-token-type";
  private static final String TOKEN_EXCHANGE_P12_FILE = "token-exchange-p12-file";
  private static final String TOKEN_EXCHANGE_P12_PASSWORD = "token-exchange-p12-password";
  private static final String TOKEN_EXCHANGE_CLIENT_ID = "token-exchange-client-id";
  private static final String DEFAULT_SUBJECT_ISSUER = "psc";

  public Backend(String id,Map<String,String> metadata) {
    this.id=id;
    this.metadata=Map.copyOf(metadata);
    if (metadata.get(TOKEN_EXCHANGE_ENDPOINT) == null) {
      throw new InvalidConfigurationException("Missing token-exchange-endpoint metadata for "+id);
    }
    if (isSet(metadata.get(TOKEN_EXCHANGE_P12_FILE)) && !isSet(metadata.get(TOKEN_EXCHANGE_P12_PASSWORD))) {
      throw new InvalidConfigurationException(
          "token-exchange-p12-file is set but token-exchange-p12-password is missing for "+id);
    }
    try{
      URI exchangeUri = new URI(metadata.get(TOKEN_EXCHANGE_ENDPOINT));
      LoggerFactory.getLogger(Backend.class).debug("Backend {} exchange token is {}", id,exchangeUri);
    } catch(URISyntaxException e) {
      throw new InvalidConfigurationException("Bad token-exchange-endpoint URI for "+id, e);
    }
  }
  
  public URI exchangeUri() {
    try {
      return new URI(metadata.get(TOKEN_EXCHANGE_ENDPOINT));
    } catch (URISyntaxException ex) {
      throw new InvalidConfigurationException("Bad token-exchange-endpoint URI for "+id, ex);
    }
  }

  /**
   * Si <code>true</code>, un échec du token exchange pour ce backend n'empêche pas l'ouverture
   * de la session : le backend reste simplement inaccessible pendant cette session.
   */
  public boolean exchangeOptional() {
    return Boolean.parseBoolean(metadata.get(TOKEN_EXCHANGE_OPTIONAL));
  }

  /**
   * Valeur de <code>subject_token_type</code> (URN complète). Par défaut
   * <code>urn:ietf:params:oauth:token-type:access_token</code> (comportement historique).
   */
  public TokenTypeURI exchangeSubjectTokenType() {
    String value = metadata.get(TOKEN_EXCHANGE_SUBJECT_TOKEN_TYPE);
    if (value == null || value.isBlank()) {
      return TokenTypeURI.ACCESS_TOKEN;
    }
    try {
      return TokenTypeURI.parse(value.trim());
    } catch (ParseException e) {
      throw new InvalidConfigurationException("Bad token-exchange-subject-token-type for "+id, e);
    }
  }

  /**
   * Certificat mTLS dédié au token exchange de ce backend, s'il est configuré.
   * Sinon, le certificat du client de la session est utilisé.
   */
  public Optional<Credential> exchangeCredential() {
    String file = metadata.get(TOKEN_EXCHANGE_P12_FILE);
    if (!isSet(file)) {
      return Optional.empty();
    }
    return Optional.of(
        new Credential(Credential.CredentialType.MTLS, metadata.get(TOKEN_EXCHANGE_P12_PASSWORD), file));
  }

  /** client_id dédié au token exchange de ce backend, s'il est configuré. */
  public Optional<String> exchangeClientId() {
    return Optional.ofNullable(metadata.get(TOKEN_EXCHANGE_CLIENT_ID)).filter(Backend::isSet);
  }

  private static boolean isSet(String value) {
    return value != null && !value.isBlank();
  }

  /** Scope à demander lors du token exchange, s'il est configuré. */
  public Optional<String> exchangeScope() {
    return Optional.ofNullable(metadata.get(TOKEN_EXCHANGE_SCOPE)).filter(s -> !s.isBlank());
  }

  /** Valeur de <code>subject_issuer</code> à envoyer ; vide si le paramètre ne doit pas être envoyé. */
  public Optional<String> exchangeSubjectIssuer() {
    if (!metadata.containsKey(TOKEN_EXCHANGE_SUBJECT_ISSUER)) {
      return Optional.of(DEFAULT_SUBJECT_ISSUER);
    }
    return Optional.ofNullable(metadata.get(TOKEN_EXCHANGE_SUBJECT_ISSUER)).filter(s -> !s.isBlank());
  }

}
