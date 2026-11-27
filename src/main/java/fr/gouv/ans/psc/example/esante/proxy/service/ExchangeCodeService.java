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

import fr.gouv.ans.psc.example.esante.proxy.config.ApplicationsConfiguration;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Codes à usage unique remis à l'application (via le navigateur) à la fin du flux Authorization
 * Code, à la place de l'identifiant de session du proxy. L'application authentifiée les échange
 * contre cet identifiant (<code>POST /session/exchange</code>). Un code est lié à l'application
 * qui a lancé le flux, expire après quelques secondes et ne sert qu'une fois.
 */
@Service
public class ExchangeCodeService {

  /** Données associées au code. */
  public record Pending(String appId, String proxySessionId, String sessionState, String nationalId, Instant expiresAt) {}

  private final SecureRandom random = new SecureRandom();
  private final Map<String, Pending> codes = new ConcurrentHashMap<>();
  private final long ttlSeconds;
  private final Clock clock;

  @Autowired
  public ExchangeCodeService(ApplicationsConfiguration cfg) {
    this(cfg.codeTtlSecondsOrDefault(), Clock.systemUTC());
  }

  ExchangeCodeService(long ttlSeconds, Clock clock) {
    this.ttlSeconds = ttlSeconds;
    this.clock = clock;
  }

  public String create(String appId, String proxySessionId, String sessionState, String nationalId) {
    purge();
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    codes.put(code, new Pending(appId, proxySessionId, sessionState, nationalId, clock.instant().plusSeconds(ttlSeconds)));
    return code;
  }

  /**
   * Consomme le code (usage unique, même en cas d'échec de contrôle).
   *
   * @throws InvalidCode si le code est inconnu, expiré, déjà utilisé ou émis pour une autre application
   */
  public Pending consume(String code, String appId) {
    Pending p = code == null ? null : codes.remove(code);
    if (p == null) {
      throw new InvalidCode("code inconnu ou déjà utilisé");
    }
    if (clock.instant().isAfter(p.expiresAt())) {
      throw new InvalidCode("code expiré");
    }
    if (!p.appId().equals(appId)) {
      throw new InvalidCode("code émis pour une autre application");
    }
    return p;
  }

  private void purge() {
    Instant now = clock.instant();
    codes.values().removeIf(p -> now.isAfter(p.expiresAt()));
  }

  /** Code invalide (réponse 400 invalid_grant). */
  public static class InvalidCode extends RuntimeException {
    public InvalidCode(String message) {
      super(message);
    }
  }
}
