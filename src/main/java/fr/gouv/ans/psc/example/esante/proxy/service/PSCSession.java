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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Représente une session PSC obtenue via authentification (CIBA ou Authorization Code).
 * Contient les tokens et les informations d'authentification retournées par le serveur PSC.
 *
 * @author edegenetais
 */
public class PSCSession {
  
  @JsonProperty("access_token")
  private String accessToken;
  
  @JsonProperty("expires_in")
  private Integer expiresIn;
  
  @JsonProperty("refresh_token")
  private String refreshToken;
  
  @JsonProperty("refresh_expires_in")
  private Integer refreshExpiresIn;
  
  @JsonProperty("token_type")
  private String tokenType;
  
  @JsonProperty("id_token")
  private String idToken;
  
  @JsonProperty("scope")
  private String scope;
  
  @JsonProperty("session_state")
  private String sessionState;
  
  /**
   * Constructeur PSCSession.
   */
  public PSCSession(
      String accessToken,
      Integer expiresIn,
      String refreshToken,
      Integer refreshExpiresIn,
      String tokenType,
      String idToken,
      String scope,
      String sessionState) {
    this.accessToken = accessToken;
    this.expiresIn = expiresIn;
    this.refreshToken = refreshToken;
    this.refreshExpiresIn = refreshExpiresIn;
    this.tokenType = tokenType;
    this.idToken = idToken;
    this.scope = scope;
    this.sessionState = sessionState;
  }
  
  /**
   * Constructeur par défaut.
   */
  public PSCSession() {}
  
  /**
   * Analyse et retourne le token d'identité en tant qu'objet JWT.
   *
   * @return Le token d'identité parsé
   * @throws TechnicalFailure En cas d'erreur de parsing du JWT
   */
  public JWT idTokenAsJWT() {
    try {
      return SignedJWT.parse(this.idToken);
    } catch (ParseException ex) {
      throw new TechnicalFailure("Échec d'interprétation du jeton JWT idToken PSC", ex);
    }
  }

  /**
   * Instant d'authentification de l'utilisateur selon PSC (claim <code>auth_time</code>, précision
   * à la seconde), lu dans l'id_token puis, à défaut, dans l'access token. Vide s'il est absent
   * ou illisible : sert uniquement aux traces de mesure.
   */
  public Optional<Instant> authTime() {
    for (String jwt : new String[] {idToken, accessToken}) {
      if (jwt == null) {
        continue;
      }
      try {
        Object value = SignedJWT.parse(jwt).getJWTClaimsSet().getClaim("auth_time");
        if (value instanceof Date d) {
          return Optional.of(d.toInstant());
        }
        if (value instanceof Number n) {
          return Optional.of(Instant.ofEpochSecond(n.longValue()));
        }
      } catch (ParseException | RuntimeException ex) {
        // jeton non JWT ou claim illisible : on essaie le suivant
      }
    }
    return Optional.empty();
  }
  
  // Getters
  public String getAccessToken() {
    return accessToken;
  }
  
  public Integer getExpiresIn() {
    return expiresIn;
  }
  
  public String getRefreshToken() {
    return refreshToken;
  }
  
  public Integer getRefreshExpiresIn() {
    return refreshExpiresIn;
  }
  
  public String getTokenType() {
    return tokenType;
  }
  
  public String getIdToken() {
    return idToken;
  }
  
  public String getScope() {
    return scope;
  }
  
  public String getSessionState() {
    return sessionState;
  }
  
  // Setters
  public void setAccessToken(String accessToken) {
    this.accessToken = accessToken;
  }
  
  public void setExpiresIn(Integer expiresIn) {
    this.expiresIn = expiresIn;
  }
  
  public void setRefreshToken(String refreshToken) {
    this.refreshToken = refreshToken;
  }
  
  public void setRefreshExpiresIn(Integer refreshExpiresIn) {
    this.refreshExpiresIn = refreshExpiresIn;
  }
  
  public void setTokenType(String tokenType) {
    this.tokenType = tokenType;
  }
  
  public void setIdToken(String idToken) {
    this.idToken = idToken;
  }
  
  public void setScope(String scope) {
    this.scope = scope;
  }
  
  public void setSessionState(String sessionState) {
    this.sessionState = sessionState;
  }
}
