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

import com.nimbusds.jwt.JWT;
import com.nimbusds.oauth2.sdk.AccessTokenResponse;
import com.nimbusds.oauth2.sdk.ParseException;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.TokenRequest;
import com.nimbusds.oauth2.sdk.TokenResponse;
import com.nimbusds.oauth2.sdk.token.AccessToken;
import com.nimbusds.oauth2.sdk.token.BearerAccessToken;
import com.nimbusds.oauth2.sdk.token.RefreshToken;
import com.nimbusds.oauth2.sdk.tokenexchange.TokenExchangeGrant;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser;
import java.io.IOException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author edegenetais
 */
public class TokenExchangeProcess {
  private static final Logger LOGGER = LoggerFactory.getLogger(TokenExchangeProcess.class);
  private static final String SUBJECT_ISSUER_KEY = "subject_issuer";

  private String clientId;
  private PSCSession session;
  private Credential cred;

  public TokenExchangeProcess(String clientId, PSCSession session, Credential cred) {
    this.clientId = clientId;
    this.session = session;
    this.cred = cred;
  }
  
  
  
  public BackendAccess getBackendAccessFromPSC(Backend b) {
    try {
      // Certificat et client_id dédiés au backend s'ils sont configurés, sinon ceux de la session.
      final Credential exchangeCred = b.exchangeCredential().orElse(cred);
      final String exchangeClientId = b.exchangeClientId().orElse(clientId);
      LOGGER
          .debug("Init token exchange on backend {}. Client id is {}{}", b.id(), exchangeClientId,
              b.exchangeCredential().isPresent() ? " (dedicated p12 " + exchangeCred.file() + ")" : "");
      URI exchangeURI = b.exchangeUri();
      BearerAccessToken token = new BearerAccessToken(session.getAccessToken());
      TokenRequest.Builder exchangeReqBuilder =
          new TokenRequest.Builder(
                  exchangeURI,
                  exchangeCred.buildAuth(exchangeClientId),
                  new TokenExchangeGrant(token, b.exchangeSubjectTokenType()));
      b.exchangeSubjectIssuer()
          .ifPresent(issuer -> exchangeReqBuilder.customParameter(SUBJECT_ISSUER_KEY, issuer));
      b.exchangeScope().ifPresent(scope -> exchangeReqBuilder.scope(Scope.parse(scope)));
      TokenRequest exchangeReq = exchangeReqBuilder.build();
      TokenResponse reponse = OIDCTokenResponseParser.parse(exchangeReq.toHTTPRequest().send());
      if (reponse.indicatesSuccess()) {
        // Réponse générique (RFC 8693) : id_token, refresh_token et refresh_expires_in
        // ne sont pas fournis par tous les serveurs (ex. DMP, Ameli).
        AccessTokenResponse successResponse = reponse.toSuccessResponse();
        final AccessToken accessTokenValue = successResponse.getTokens().getAccessToken();
        String accessToken = accessTokenValue.getValue();
        long renewalTime = accessTokenValue.getLifetime();
        RefreshToken refreshTokenValue = successResponse.getTokens().getRefreshToken();
        String refreshToken = refreshTokenValue == null ? null : refreshTokenValue.getValue();
        Number refreshTokenLifetime =
            successResponse.toJSONObject().getAsNumber("refresh_expires_in");
        if (refreshTokenLifetime != null && refreshTokenLifetime.longValue() > 0) {
          renewalTime =
              renewalTime > 0
                  ? Math.min(renewalTime, refreshTokenLifetime.longValue())
                  : refreshTokenLifetime.longValue();
        }
        // Durées seulement (jamais le jeton) : validité du jeton d'API, non renouvelé automatiquement par /send
        LOGGER.debug(
            "Token exchange succeeded for backend {} (expires_in={} s, refresh_expires_in={} s).",
            b.id(), accessTokenValue.getLifetime(), refreshTokenLifetime);
        return new BackendAccess(accessToken, renewalTime, refreshToken);
      } else if(reponse.toErrorResponse().getErrorObject().getHTTPStatusCode() >= 502 && reponse.toErrorResponse().getErrorObject().getHTTPStatusCode()<=504) {
        throw new UnavailableBackend(reponse.toErrorResponse().getErrorObject().getHTTPStatusCode(), b.id()+" token exchange");
      } else {

        LOGGER
            .error(
                "Token exchange for {} failed for client {}. {}",b.id(),clientId,
                reponse.toErrorResponse().toJSONObject());
        String nationalId=null;
        try {
          JWT accessToken = session.idTokenAsJWT();
          nationalId = accessToken.getJWTClaimsSet().getStringClaim("SubjectNameID");
        } catch(Exception e) {
          LOGGER.warn("Failed to extract nationalId from id token while reporting token exchange failure.",e);
        }
        throw new AuthenticationFailure(reponse.toErrorResponse(),clientId,nationalId);
      }
    } catch (IOException | ParseException ex) {
      throw new TechnicalFailure("Failed to call ID server for token echange on backend " + b.id() + " for " + clientId, ex);
    }
  }
}
