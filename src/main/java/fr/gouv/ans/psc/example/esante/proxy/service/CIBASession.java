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

/**
 * Alias pour backward compatibility.
 * {@link PSCSession} doit être utilisé à la place.
 *
 * @deprecated Utilisez {@link PSCSession} à la place.
 * @author edegenetais
 */
@Deprecated(forRemoval = false, since = "0.0.3")
public class CIBASession extends PSCSession {
  
  /**
   * Constructeur pour créer une CIBASession.
   *
   * @deprecated Utilisez {@link PSCSession} à la place.
   */
  @Deprecated(forRemoval = false, since = "0.0.3")
  public CIBASession(
      String accessToken,
      Integer expiresIn,
      String refreshToken,
      Integer refreshExpiresIn,
      String tokenType,
      String idToken,
      String scope,
      String sessionState) {
    super(accessToken, expiresIn, refreshToken, refreshExpiresIn, tokenType, idToken, scope, sessionState);
  }
}

