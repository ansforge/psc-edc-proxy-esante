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

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import fr.gouv.ans.psc.example.esante.proxy.config.ApplicationsConfiguration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Authentification des applications auprès du proxy par JWT signé (<code>private_key_jwt</code>,
 * RFC 7523) : signature vérifiée avec la clé publique déclarée dans <code>proxy-auth.applications
 * </code>, <code>iss</code> = <code>sub</code> = identifiant de l'application, <code>aud</code> =
 * audience du proxy, durée de vie courte et <code>jti</code> à usage unique.
 */
@Service
public class AppAuthenticationService {

  /** Type d'assertion client attendu (RFC 7523). */
  public static final String JWT_BEARER = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";

  static final long MAX_LIFETIME_SECONDS = 300;
  static final long CLOCK_SKEW_SECONDS = 30;

  private static final Logger LOGGER = LoggerFactory.getLogger(AppAuthenticationService.class);

  private final ApplicationsConfiguration cfg;
  private final Map<String, PublicKey> keys = new ConcurrentHashMap<>();
  /** jti déjà vus, jusqu'à leur expiration (anti-rejeu). */
  private final Map<String, Instant> jtiVus = new ConcurrentHashMap<>();

  public AppAuthenticationService(ApplicationsConfiguration cfg) {
    this.cfg = cfg;
    cfg.applicationsOrEmpty().keySet().forEach(app -> LOGGER.info("Application déclarée : {}", app));
  }

  public boolean isKnown(String appId) {
    return appId != null && cfg.applicationsOrEmpty().containsKey(appId);
  }

  /**
   * Vérifie l'assertion et retourne l'identifiant de l'application authentifiée.
   *
   * @throws AppAuthenticationFailure si l'assertion est invalide
   */
  public String authenticate(String clientAssertionType, String clientAssertion) {
    if (!JWT_BEARER.equals(clientAssertionType)) {
      throw new AppAuthenticationFailure("client_assertion_type attendu : " + JWT_BEARER);
    }
    if (clientAssertion == null || clientAssertion.isBlank()) {
      throw new AppAuthenticationFailure("client_assertion absent");
    }
    try {
      SignedJWT jwt = SignedJWT.parse(clientAssertion);
      JWTClaimsSet claims = jwt.getJWTClaimsSet();
      String appId = claims.getIssuer();
      if (!isKnown(appId)) {
        throw new AppAuthenticationFailure("application inconnue : " + appId);
      }
      if (!jwt.verify(verifier(appId))) {
        throw new AppAuthenticationFailure("signature invalide");
      }
      if (!appId.equals(claims.getSubject())) {
        throw new AppAuthenticationFailure("sub différent de iss");
      }
      if (claims.getAudience() == null || !claims.getAudience().contains(cfg.audienceOrDefault())) {
        throw new AppAuthenticationFailure("aud attendu : " + cfg.audienceOrDefault());
      }
      Instant now = Instant.now();
      Date exp = claims.getExpirationTime();
      if (exp == null || exp.toInstant().isBefore(now.minusSeconds(CLOCK_SKEW_SECONDS))) {
        throw new AppAuthenticationFailure("JWT expiré ou sans exp");
      }
      if (exp.toInstant().isAfter(now.plusSeconds(MAX_LIFETIME_SECONDS + CLOCK_SKEW_SECONDS))) {
        throw new AppAuthenticationFailure("durée de vie du JWT supérieure à " + MAX_LIFETIME_SECONDS + " s");
      }
      String jti = claims.getJWTID();
      if (jti == null || jti.isBlank()) {
        throw new AppAuthenticationFailure("jti absent");
      }
      jtiVus.entrySet().removeIf(e -> e.getValue().isBefore(now.minusSeconds(CLOCK_SKEW_SECONDS)));
      if (jtiVus.putIfAbsent(appId + "|" + jti, exp.toInstant()) != null) {
        throw new AppAuthenticationFailure("JWT rejoué (jti déjà utilisé)");
      }
      return appId;
    } catch (ParseException | JOSEException e) {
      throw new AppAuthenticationFailure("JWT illisible : " + e.getMessage());
    }
  }

  private JWSVerifier verifier(String appId) throws JOSEException {
    PublicKey key = keys.computeIfAbsent(appId, this::loadKey);
    if (key instanceof ECPublicKey ec) {
      return new ECDSAVerifier(ec);
    }
    if (key instanceof RSAPublicKey rsa) {
      return new RSASSAVerifier(rsa);
    }
    throw new AppAuthenticationFailure("type de clé non géré pour " + appId);
  }

  private PublicKey loadKey(String appId) {
    ApplicationsConfiguration.Application app = cfg.applicationsOrEmpty().get(appId);
    try {
      String pem =
          app.publicKey() != null && !app.publicKey().isBlank()
              ? app.publicKey()
              : Files.readString(Path.of(app.publicKeyFile()));
      byte[] der =
          Base64.getMimeDecoder()
              .decode(pem.replaceAll("-----(BEGIN|END) PUBLIC KEY-----", "").replaceAll("\\s", ""));
      X509EncodedKeySpec spec = new X509EncodedKeySpec(der);
      for (String algo : new String[] {"EC", "RSA"}) {
        try {
          return KeyFactory.getInstance(algo).generatePublic(spec);
        } catch (java.security.spec.InvalidKeySpecException e) {
          // essai de l'algorithme suivant
        }
      }
      throw new TechnicalFailure("Clé publique illisible pour l'application " + appId, null);
    } catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException e) {
      if (e instanceof TechnicalFailure tf) {
        throw tf;
      }
      throw new TechnicalFailure("Chargement de la clé publique de l'application " + appId + " impossible", e);
    }
  }

  /** Échec d'authentification d'une application (réponse 401 invalid_client). */
  public static class AppAuthenticationFailure extends RuntimeException {
    public AppAuthenticationFailure(String message) {
      super(message);
    }
  }
}
