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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** Codes à usage unique : expiration, usage unique, lien avec l'application. */
public class ExchangeCodeServiceTest {

  /** Horloge réglable. */
  static class Horloge extends Clock {
    Instant t = Instant.parse("2026-11-27T10:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return t;
    }
  }

  @Test
  public void codeExpireApresSaDureeDeVie() {
    Horloge h = new Horloge();
    ExchangeCodeService s = new ExchangeCodeService(30, h);
    String code = s.create("app", "session-1", "etat", "8001");
    h.t = h.t.plus(Duration.ofSeconds(31));
    Assertions.assertThrows(ExchangeCodeService.InvalidCode.class, () -> s.consume(code, "app"));
  }

  @Test
  public void codeLieALApplicationEtAUsageUnique() {
    ExchangeCodeService s = new ExchangeCodeService(30, new Horloge());
    String code = s.create("app", "session-1", "etat", "8001");
    // Une autre application ne peut pas l'utiliser, et la tentative le consomme
    Assertions.assertThrows(ExchangeCodeService.InvalidCode.class, () -> s.consume(code, "autre"));
    Assertions.assertThrows(ExchangeCodeService.InvalidCode.class, () -> s.consume(code, "app"));

    String code2 = s.create("app", "session-2", "etat", "8001");
    Assertions.assertNotEquals(code, code2);
    Assertions.assertEquals("session-2", s.consume(code2, "app").proxySessionId());
    Assertions.assertThrows(ExchangeCodeService.InvalidCode.class, () -> s.consume(code2, "app"));
    Assertions.assertThrows(ExchangeCodeService.InvalidCode.class, () -> s.consume(null, "app"));
  }
}
