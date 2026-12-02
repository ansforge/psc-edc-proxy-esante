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

import com.nimbusds.jose.util.IOUtils;
import com.nimbusds.jwt.JWT;
import com.nimbusds.oauth2.sdk.AuthorizationCode;
import com.nimbusds.oauth2.sdk.AuthorizationCodeGrant;
import com.nimbusds.oauth2.sdk.ParseException;
import com.nimbusds.oauth2.sdk.RefreshTokenGrant;
import com.nimbusds.oauth2.sdk.ResponseType;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.TokenRequest;
import com.nimbusds.oauth2.sdk.TokenResponse;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.oauth2.sdk.auth.ClientAuthentication;
import com.nimbusds.oauth2.sdk.auth.PKITLSClientAuthentication;
import com.nimbusds.oauth2.sdk.http.HTTPRequest;
import com.nimbusds.oauth2.sdk.http.HTTPResponse;
import com.nimbusds.oauth2.sdk.token.BearerAccessToken;
import com.nimbusds.openid.connect.sdk.UserInfoRequest;
import com.nimbusds.oauth2.sdk.token.RefreshToken;
import com.nimbusds.openid.connect.sdk.AuthenticationRequest;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponse;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser;
import com.nimbusds.openid.connect.sdk.claims.ACR;
import com.nimbusds.openid.connect.sdk.op.OIDCProviderMetadata;
import fr.gouv.ans.psc.example.esante.proxy.config.PSCConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Service de gestion du flux Authorization Code (et refresh token) PSC.
 *
 * @author edegenetais
 */
@Component
public class AuthorizationCodeFlowService {

  private static final Logger LOGGER = LoggerFactory.getLogger(AuthorizationCodeFlowService.class);

  private PSCConfiguration cfg;

  public AuthorizationCodeFlowService(@Autowired PSCConfiguration cfg) {
    this.cfg = cfg;
  }

  private OIDCProviderMetadata getMetadata() {
    try (InputStream providerConfigurationIn = cfg.getDiscoveryURL().toURL().openStream()) {
      String pscConfigData =
          IOUtils.readInputStreamToString(providerConfigurationIn, Charset.forName("UTF-8"));
      return OIDCProviderMetadata.parse(pscConfigData);
    } catch (ParseException | IOException e) {
      throw new TechnicalFailure("Échec lors du chargement des metadonnées PSC", e);
    }
  }

  /**
   * Génère l'URI d'autorisation pour le flux Authorization Code.
   *
   * @param clientId L'identifiant du client
   * @param redirectUri L'URI de redirection après authentification
   * @param state Un paramètre de sécurité pour éviter les attaques CSRF
   * @param nonce Un paramètre de sécurité pour vérifier l'intégrité des tokens
   * @return L'URI d'autorisation complète à rediriger vers l'utilisateur
   * @throws IOException En cas d'erreur de communication
   * @throws ParseException En cas d'erreur de parsing des métadonnées
   */
  public URI buildAuthorizationCodeFlowURI(
      String clientId, URI redirectUri, String state, String nonce)
      throws IOException, ParseException {
    return buildAuthorizationCodeFlowURI(clientId, redirectUri, state, nonce, false);
  }

  /**
   * Génère l'URI d'autorisation pour le flux Authorization Code, en forçant au besoin une nouvelle
   * authentification.
   *
   * @param forceLogin {@code true} : ajoute {@code prompt=login} (OpenID Connect Core 1.0 § 3.1.2.1) ; PSC
   *     redemande l'authentification même si le navigateur a déjà une session SSO, ce qui permet à un
   *     autre utilisateur de se connecter depuis le même navigateur (changement d'utilisateur sur un poste
   *     partagé)
   */
  public URI buildAuthorizationCodeFlowURI(
      String clientId, URI redirectUri, String state, String nonce, boolean forceLogin)
      throws IOException, ParseException {

    LOGGER.debug("Building authorization code flow URI for client {} (forceLogin={})", clientId, forceLogin);

    OIDCProviderMetadata providerMetadata = getMetadata();
    final Credential credential = this.cfg.getSecret(clientId);

    if (credential == null) {
      throw new UnknownClientId(clientId, "");
    }

    AuthenticationRequest.Builder builder =
        new AuthenticationRequest.Builder(
                new ResponseType(ResponseType.Value.CODE),
                new Scope("openid", "scope_all"),
                new com.nimbusds.oauth2.sdk.id.ClientID(clientId),
                redirectUri)
            .state(new com.nimbusds.oauth2.sdk.id.State(state))
            .nonce(new com.nimbusds.openid.connect.sdk.Nonce(nonce))
            .endpointURI(providerMetadata.getAuthorizationEndpointURI())
            .acrValues(List.of(new ACR("eidas1")));
    if (forceLogin) {
      builder.prompt(new com.nimbusds.openid.connect.sdk.Prompt(com.nimbusds.openid.connect.sdk.Prompt.Type.LOGIN));
    }

    return builder.build().toURI();
  }

  /**
   * Traite le code d'autorisation reçu du serveur PSC après l'authentification
   * de l'utilisateur et obtient les tokens d'accès et d'identité.
   *
   * @param clientId L'identifiant du client
   * @param authorizationCode Le code d'autorisation reçu du serveur PSC
   * @param redirectUri L'URI de redirection utilisée pour la requête d'autorisation
   * @return Une session PSCSession contenant les tokens et les informations d'authentification
   * @throws IOException En cas d'erreur de communication
   * @throws ParseException En cas d'erreur de parsing de la réponse
   */
  public PSCSession handleAuthorizationCodeCallback(
      String clientId, String authorizationCode, URI redirectUri)
      throws IOException, ParseException {

    LOGGER.debug("Processing authorization code callback for client {}", clientId);

    OIDCProviderMetadata providerMetadata = getMetadata();
    final Credential credential = this.cfg.getSecret(clientId);

    if (credential == null) {
      throw new UnknownClientId(clientId, "");
    }

    final ClientAuthentication clientAuthentication = credential.buildAuth(clientId);

    AuthorizationCodeGrant authorizationCodeGrant =
        new AuthorizationCodeGrant(new AuthorizationCode(authorizationCode), redirectUri);

    TokenRequest tokenRequest =
        new TokenRequest.Builder(
                providerMetadata.getTokenEndpointURI(), clientAuthentication, authorizationCodeGrant)
            .build();

    TokenResponse tokenResponse = OIDCTokenResponseParser.parse(tokenRequest.toHTTPRequest().send());

    if (tokenResponse.indicatesSuccess()) {
      OIDCTokenResponse successResponse = (OIDCTokenResponse) tokenResponse.toSuccessResponse();
      JWT idToken = successResponse.getOIDCTokens().getIDToken();
      BearerAccessToken accessToken = successResponse.getOIDCTokens().getBearerAccessToken();
      RefreshToken refreshToken = successResponse.getOIDCTokens().getRefreshToken();

      // Durées seulement (jamais les jetons) : expires_in de l'access token PSC, refresh_expires_in (inactivité
      // restante de la session PSC, plafonnée par sa durée maximale)
      LOGGER.debug(
          "Successfully obtained tokens via Authorization Code Flow (expires_in={} s, refresh_expires_in={} s)",
          accessToken.getLifetime(), successResponse.toJSONObject().get("refresh_expires_in"));

      return new PSCSession(
          accessToken.getValue(),
          (int) accessToken.getLifetime(),
          refreshToken.toString(),
          Integer.parseInt(String.valueOf(successResponse.toJSONObject().get("refresh_expires_in"))),
          accessToken.getType().getValue(),
          idToken.getParsedString(),
          (String) accessToken.toJSONObject().get("scope"),
          (String) successResponse.toJSONObject().get("session_state"));
    } else if (tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode() >= 502
        && tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode() <= 504) {
      throw new UnavailableBackend(
          tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode(),
          "Pro Santé Connect");
    } else {
      LOGGER.error(
          "Authorization code token exchange failed : {}",
          tokenResponse.toErrorResponse().toJSONObject());
      throw new AuthenticationFailure(tokenResponse.toErrorResponse(), clientId, "");
    }
  }

  /**
   * Rafraîchit un token d'accès expiré en utilisant le refresh token.
   *
   * @param clientId L'identifiant du client
   * @param refreshTokenValue La valeur du refresh token
   * @return Une nouvelle session PSCSession avec les tokens rafraîchis
   * @throws IOException En cas d'erreur de communication
   * @throws ParseException En cas d'erreur de parsing de la réponse
   */
  public PSCSession refreshAccessToken(String clientId, String refreshTokenValue)
      throws IOException, ParseException {

    LOGGER.debug("Refreshing access token for client {}", clientId);

    OIDCProviderMetadata providerMetadata = getMetadata();
    final Credential credential = this.cfg.getSecret(clientId);

    if (credential == null) {
      throw new UnknownClientId(clientId, "");
    }

    final ClientAuthentication clientAuthentication = credential.buildAuth(clientId);

    RefreshTokenGrant refreshGrant = new RefreshTokenGrant(new RefreshToken(refreshTokenValue));
    TokenRequest tokenRequest =
        new TokenRequest.Builder(
                providerMetadata.getTokenEndpointURI(), clientAuthentication, refreshGrant)
            .build();

    TokenResponse tokenResponse = OIDCTokenResponseParser.parse(tokenRequest.toHTTPRequest().send());

    if (tokenResponse.indicatesSuccess()) {
      OIDCTokenResponse successResponse = (OIDCTokenResponse) tokenResponse.toSuccessResponse();
      JWT idToken = successResponse.getOIDCTokens().getIDToken();
      BearerAccessToken accessToken = successResponse.getOIDCTokens().getBearerAccessToken();
      RefreshToken newRefreshToken = successResponse.getOIDCTokens().getRefreshToken();

      LOGGER.debug(
          "Successfully refreshed access token (expires_in={} s, refresh_expires_in={} s)",
          accessToken.getLifetime(), successResponse.toJSONObject().get("refresh_expires_in"));

      return new PSCSession(
          accessToken.getValue(),
          (int) accessToken.getLifetime(),
          newRefreshToken.toString(),
          Integer.parseInt(String.valueOf(successResponse.toJSONObject().get("refresh_expires_in"))),
          accessToken.getType().getValue(),
          idToken.getParsedString(),
          (String) accessToken.toJSONObject().get("scope"),
          (String) successResponse.toJSONObject().get("session_state"));
    } else if (tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode() >= 502
        && tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode() <= 504) {
      throw new UnavailableBackend(
          tokenResponse.toErrorResponse().getErrorObject().getHTTPStatusCode(),
          "Pro Santé Connect");
    } else {
      LOGGER.error(
          "Token refresh failed : {}",
          tokenResponse.toErrorResponse().toJSONObject());
      throw new AuthenticationFailure(tokenResponse.toErrorResponse(), clientId, "");
    }
  }

  /**
   * Interroge l'endpoint userinfo de PSC avec l'access token de la session, en mTLS avec le
   * certificat du client si celui-ci est de type MTLS (jeton lié au certificat).
   *
   * @param clientId L'identifiant du client de la session
   * @param pscSession La session PSC (access token)
   * @return Les claims userinfo (réponse JSON, ou contenu du JWT si PSC renvoie application/jwt)
   * @throws UserInfoFailure si PSC refuse le jeton (401/403, par exemple jeton expiré)
   */
  public Map<String, Object> fetchUserInfo(String clientId, PSCSession pscSession)
      throws IOException, ParseException {

    OIDCProviderMetadata providerMetadata = getMetadata();
    final Credential credential = this.cfg.getSecret(clientId);
    if (credential == null) {
      throw new UnknownClientId(clientId, "");
    }
    URI userInfoEndpoint = providerMetadata.getUserInfoEndpointURI();
    if (userInfoEndpoint == null) {
      throw new TechnicalFailure("Pas d'endpoint userinfo dans les métadonnées PSC", null);
    }

    HTTPRequest httpRequest =
        new UserInfoRequest(userInfoEndpoint, new BearerAccessToken(pscSession.getAccessToken()))
            .toHTTPRequest();
    if (credential.buildAuth(clientId) instanceof PKITLSClientAuthentication mtls) {
      httpRequest.setSSLSocketFactory(mtls.getSSLSocketFactory());
    }
    HTTPResponse httpResponse = httpRequest.send();

    int status = httpResponse.getStatusCode();
    if (status == 200) {
      String contentType = httpResponse.getHeaderValue("Content-Type");
      if (contentType != null && contentType.toLowerCase().startsWith("application/jwt")) {
        try {
          return JWTParser.parse(httpResponse.getBody()).getJWTClaimsSet().toJSONObject();
        } catch (java.text.ParseException e) {
          throw new TechnicalFailure("Réponse userinfo PSC (JWT) illisible", e);
        }
      }
      return httpResponse.getBodyAsJSONObject();
    } else if (status >= 502 && status <= 504) {
      throw new UnavailableBackend(status, "Pro Santé Connect");
    } else {
      LOGGER.error("Userinfo PSC refusé : HTTP {} {}", status, httpResponse.getHeaderValue("WWW-Authenticate"));
      throw new UserInfoFailure(status);
    }
  }

  /** Échec de l'appel userinfo PSC (statut HTTP renvoyé par PSC). */
  public static class UserInfoFailure extends RuntimeException {
    private final int status;

    public UserInfoFailure(int status) {
      super("Échec de l'appel userinfo PSC (HTTP " + status + ")");
      this.status = status;
    }

    public int getStatus() {
      return status;
    }
  }
}
