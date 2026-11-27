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

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Lecture de l'auth_time du jeton PSC (traces de mesure).
 */
class PSCSessionAuthTimeTest {
  private static final byte[] KEY = "cle-de-test-hmac-256-bits-minimum!!".getBytes();

  private static String jwt(JWTClaimsSet claims) throws Exception {
    SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
    jwt.sign(new MACSigner(KEY));
    return jwt.serialize();
  }

  private static PSCSession session(String idToken, String accessToken) {
    return new PSCSession(accessToken, 300, "refresh", 600, "Bearer", idToken, "openid", "state");
  }

  @Test
  void authTimeIsReadFromIdToken() throws Exception {
    Instant t = Instant.ofEpochSecond(1_795_000_000L);
    String id = jwt(new JWTClaimsSet.Builder().subject("u").claim("auth_time", Date.from(t)).build());
    assertEquals(Optional.of(t), session(id, "opaque-token").authTime());
  }

  @Test
  void authTimeFallsBackToAccessToken() throws Exception {
    Instant t = Instant.ofEpochSecond(1_795_000_123L);
    String id = jwt(new JWTClaimsSet.Builder().subject("u").build());
    String at = jwt(new JWTClaimsSet.Builder().subject("u").claim("auth_time", t.getEpochSecond()).build());
    assertEquals(Optional.of(t), session(id, at).authTime());
  }

  @Test
  void missingAuthTimeIsEmpty() throws Exception {
    String id = jwt(new JWTClaimsSet.Builder().subject("u").build());
    assertEquals(Optional.empty(), session(id, "opaque-token").authTime());
    assertEquals(Optional.empty(), session(null, null).authTime());
  }
}
