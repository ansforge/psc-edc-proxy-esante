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
package fr.gouv.ans.psc.example.esante.proxy.controller;

import fr.gouv.ans.psc.example.esante.proxy.service.AppAuthenticationService;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Pour une session ouverte par une application (flux Authorization Code avec <code>appId</code>),
 * chaque appel lié à la session (<code>/send/**</code>, <code>/userinfo</code>, <code>/refresh</code>,
 * <code>/disconnect</code>) doit porter l'en-tête <code>Client-Assertion</code> : un JWT signé par
 * cette même application (RFC 7523, <code>jti</code> à usage unique). L'identifiant de session seul
 * ne suffit donc plus. L'en-tête est retiré avant la transmission aux API.
 *
 * <p>Les sessions ouvertes sans <code>appId</code> (CIBA, ancien mode) ne sont pas concernées.
 */
@Component
@Order(Integer.MIN_VALUE + 10)
public class AppAssertionFilter implements WebFilter {

  /** En-tête portant le JWT signé de l'application. */
  public static final String HEADER = "Client-Assertion";

  private static final Logger LOGGER = LoggerFactory.getLogger(AppAssertionFilter.class);

  private final AppAuthenticationService appAuthService;

  public AppAssertionFilter(AppAuthenticationService appAuthService) {
    this.appAuthService = appAuthService;
  }

  static boolean protege(String path) {
    return path.startsWith("/send/")
        || path.equals("/userinfo")
        || path.equals("/refresh")
        || path.equals("/disconnect");
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String path = exchange.getRequest().getPath().pathWithinApplication().value();
    if (!protege(path)) {
      return chain.filter(exchange);
    }
    return exchange
        .getSession()
        .flatMap(
            session -> {
              String appId = session.getAttribute(SessionAttributes.APP_ID);
              if (appId == null || !session.isStarted()) {
                return chain.filter(exchange); // session hors mode application (ou inconnue)
              }
              String assertion = exchange.getRequest().getHeaders().getFirst(HEADER);
              if (assertion == null || assertion.isBlank()) {
                return refuser(exchange, "en-tête " + HEADER + " absent");
              }
              String authentifiee;
              try {
                authentifiee = appAuthService.authenticate(AppAuthenticationService.JWT_BEARER, assertion);
              } catch (AppAuthenticationService.AppAuthenticationFailure e) {
                return refuser(exchange, e.getMessage());
              }
              if (!appId.equals(authentifiee)) {
                return refuser(exchange, "JWT émis par " + authentifiee + ", session ouverte par " + appId);
              }
              // Le JWT de l'application n'est pas transmis aux API
              ServerWebExchange sansEntete =
                  exchange.mutate().request(r -> r.headers(h -> h.remove(HEADER))).build();
              return chain.filter(sansEntete);
            });
  }

  private Mono<Void> refuser(ServerWebExchange exchange, String motif) {
    LOGGER.warn("Appel {} refusé : {}", exchange.getRequest().getPath().value(), motif);
    var response = exchange.getResponse();
    response.setStatusCode(HttpStatus.UNAUTHORIZED);
    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    String json =
        "{\"error\":\"invalid_client\",\"error_description\":\""
            + motif.replace("\\", "\\\\").replace("\"", "\\\"")
            + "\"}";
    return response.writeWith(Mono.just(response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8))));
  }
}
