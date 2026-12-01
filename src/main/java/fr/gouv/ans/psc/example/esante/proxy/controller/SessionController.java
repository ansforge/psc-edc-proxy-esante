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

import fr.gouv.ans.psc.example.esante.proxy.model.Connection;
import fr.gouv.ans.psc.example.esante.proxy.model.Session;
import fr.gouv.ans.psc.example.esante.proxy.model.TraceType;
import fr.gouv.ans.psc.example.esante.proxy.service.AuthorizationCodeFlowService;
import fr.gouv.ans.psc.example.esante.proxy.service.BackendAuthentication;
import fr.gouv.ans.psc.example.esante.proxy.service.BackendAuthenticationService;
import fr.gouv.ans.psc.example.esante.proxy.service.BaseTraceData;
import fr.gouv.ans.psc.example.esante.proxy.service.PSCSession;
import fr.gouv.ans.psc.example.esante.proxy.service.PSCSessionService;
import fr.gouv.ans.psc.example.esante.proxy.service.TechnicalFailure;
import fr.gouv.ans.psc.example.esante.proxy.service.TraceService;
import fr.gouv.ans.psc.example.esante.proxy.config.ApplicationsConfiguration;
import fr.gouv.ans.psc.example.esante.proxy.service.AppAuthenticationService;
import fr.gouv.ans.psc.example.esante.proxy.service.ExchangeCodeService;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.Callable;
import org.springframework.http.MediaType;
import org.springframework.web.server.ServerWebExchange;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.WebSession;
import reactor.core.publisher.Mono;

/**
 * Ce contrôleur gère les sessions (méthodes `/connect` et `/disconnect`).
 *
 * @author edegenetais
 */
@RestController
public class SessionController {
  private final PSCSessionService cibaService;
  private final AuthorizationCodeFlowService authCodeService;
  private final BackendAuthenticationService backendAuthService;
  private final TraceService traceSrv;

  private static final Logger LOGGER = LoggerFactory.getLogger(SessionController.class);

  private final AppAuthenticationService appAuthService;
  private final ExchangeCodeService exchangeCodes;
  private final ApplicationsConfiguration appsCfg;
  private final org.springframework.web.server.session.WebSessionIdResolver sessionIdResolver;

  public SessionController(
      @Autowired PSCSessionService cibaService,
      @Autowired AuthorizationCodeFlowService authCodeService,
      @Autowired BackendAuthenticationService backendAuthService,
      @Autowired TraceService traceSrv,
      @Autowired AppAuthenticationService appAuthService,
      @Autowired ExchangeCodeService exchangeCodes,
      @Autowired ApplicationsConfiguration appsCfg,
      @Autowired org.springframework.web.server.session.WebSessionIdResolver sessionIdResolver
  ) {
    this.sessionIdResolver = sessionIdResolver;
    this.cibaService = cibaService;
    this.authCodeService = authCodeService;
    this.backendAuthService = backendAuthService;
    this.traceSrv = traceSrv;
    this.appAuthService = appAuthService;
    this.exchangeCodes = exchangeCodes;
    this.appsCfg = appsCfg;
  }

  /**
   * Échange d'un code à usage unique (remis à l'application à la fin du flux Authorization Code)
   * contre l'identifiant de session du proxy. Appel de serveur à serveur ; l'application
   * s'authentifie par un JWT signé (RFC 7523) :
   *
   * <pre>
   * POST /session/exchange   (application/x-www-form-urlencoded)
   *   code=…&amp;client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer&amp;client_assertion=&lt;JWT&gt;
   * 200 {"proxy_session_id": "…", "session_state": "…", "national_id": "…"}
   * 401 {"error": "invalid_client"} · 400 {"error": "invalid_grant"}
   * </pre>
   */
  @PostMapping(value = "/session/exchange", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
  public Mono<ResponseEntity<Map<String, Object>>> exchangeCode(ServerWebExchange exchange) {
    return exchange
        .getFormData()
        .map(
            form -> {
              String appId;
              try {
                appId = appAuthService.authenticate(form.getFirst("client_assertion_type"), form.getFirst("client_assertion"));
              } catch (AppAuthenticationService.AppAuthenticationFailure e) {
                LOGGER.warn("Échange de code refusé (application non authentifiée) : {}", e.getMessage());
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.<String, Object>of("error", "invalid_client", "error_description", e.getMessage()));
              }
              try {
                ExchangeCodeService.Pending p = exchangeCodes.consume(form.getFirst("code"), appId);
                LOGGER.debug("Code échangé par l'application {}", appId);
                Map<String, Object> body = new java.util.LinkedHashMap<>();
                body.put("proxy_session_id", p.proxySessionId());
                body.put("session_state", p.sessionState());
                body.put("national_id", p.nationalId());
                return ResponseEntity.ok(body);
              } catch (ExchangeCodeService.InvalidCode e) {
                LOGGER.warn("Échange de code refusé pour {} : {}", appId, e.getMessage());
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.<String, Object>of("error", "invalid_grant", "error_description", e.getMessage()));
              }
            });
  }

  @PostMapping("/connect")
  public Mono<Session> connect(
      @RequestBody Connection connection, 
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData, 
      WebSession webSession) {
    connection.validate();
    if(webSession!=null && webSession.isStarted()) {
      traceSrv.record(
          TraceType.CONNECT_REPLAY,
          TraceHelper.getSessionTraceData(webSession),
          baseTraceData,
          null);
      throw new Reconnect();
    }
    Callable<Session> sessionSupplier =
        () -> {
          try {
            final long connectStart = System.nanoTime();
            String sessionId = webSession.getId();
            webSession.getAttributes().put(SessionAttributes.CLIENT_ID, connection.clientId());
            webSession.getAttributes().put(SessionAttributes.NATIONAL_ID, connection.nationalId());
            PSCSession pscSession =
                this.cibaService.cibaAuthentication(
                    connection.bindingMessage(),
                    connection.nationalId(),
                    connection.clientId(),
                    connection.channel());
            // Mesure : de la réussite du /token PSC (fin du CIBA) à la fin de tous les token exchanges.
            final long pscTokenObtainedAt = System.nanoTime();
            webSession.getAttributes().put(SessionAttributes.PSC_SESSION, pscSession);

            BackendAuthentication backendAuth =
                this.backendAuthService.authenticate(pscSession, connection.clientId());
            final long end = System.nanoTime();
            LOGGER.info(
                "[connect timing] client {} : PSC token -> fin des token exchanges = {} ms | /connect total = {} ms (dont CIBA = {} ms)",
                connection.clientId(),
                (end - pscTokenObtainedAt) / 1_000_000,
                (end - connectStart) / 1_000_000,
                (pscTokenObtainedAt - connectStart) / 1_000_000);
            // Délai ressenti après la validation e-CPS : depuis l'auth_time du jeton PSC (horloge PSC,
            // précision 1 s) jusqu'à maintenant (horloge locale). Fiable si les horloges sont synchronisées.
            final java.time.Instant nowWall = java.time.Instant.now();
            final long exchangesMs = (end - pscTokenObtainedAt) / 1_000_000;
            pscSession.authTime().ifPresentOrElse(
                authTime -> LOGGER.info(
                    "[connect timing] validation e-CPS (auth_time PSC {}) -> fin des token exchanges ≈ {} ms "
                        + "(dont jeton PSC -> fin des token exchanges = {} ms ; précision ±1 s, horloges PSC/locale)",
                    authTime,
                    java.time.Duration.between(authTime, nowWall).toMillis(),
                    exchangesMs),
                () -> LOGGER.info("[connect timing] auth_time absent du jeton PSC : délai après validation e-CPS non mesurable"));
            webSession.getAttributes().put(SessionAttributes.BACKEND_AUTH_ATTR, backendAuth);

            webSession.start();
            LOGGER.debug("MaxIdleTime in seconds : {}",webSession.getMaxIdleTime().getSeconds());
            final Session session = new Session(sessionId, pscSession.getSessionState());
            webSession.getAttributes().put(SessionAttributes.PROXY_API_SESSION, session);
            this.traceSrv.record(
                TraceType.CONNECT_SUCCESS,
                TraceHelper.getSessionTraceData(webSession),
                baseTraceData,
                null);
            return session;
          } catch (RuntimeException re) {
            if (webSession != null) {
              webSession.invalidate().block();
            }
            this.traceSrv.record(
                TraceType.CONNECT_FAILURE,
                TraceHelper.getSessionTraceData(webSession),
                baseTraceData,
                null);
            throw re;
          }
        };

    return Mono.fromCallable(sessionSupplier);
  }

  @GetMapping("/authorize")
  public Mono<Void> authorize(
      @RequestParam String clientId,
      @RequestParam URI redirectUri,
      @RequestParam String state,
      @RequestParam String nonce,
      @RequestParam(required = false) String postAuthRedirect,
      @RequestParam(required = false) String appId,
      @RequestParam(required = false) String prompt,
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData,
      WebSession webSession,
      ServerWebExchange exchange,
      ServerHttpResponse httpResponse) {
    // Le navigateur présente une session déjà authentifiée (cookie proxy_session_id) : une nouvelle
    // connexion ne doit pas la réutiliser, sinon elle remplacerait les jetons de l'utilisateur précédent,
    // que d'autres postes peuvent encore utiliser (changement d'utilisateur sur un poste partagé). Le
    // navigateur oublie ce cookie et revient sur /authorize : la connexion obtient une session neuve ;
    // l'ancienne reste intacte pour ceux qui la référencent.
    if (webSession.getAttribute(SessionAttributes.PSC_SESSION) != null) {
      LOGGER.debug("/authorize avec une session déjà authentifiée : nouvelle session pour cette connexion");
      sessionIdResolver.expireSession(exchange);
      String query = exchange.getRequest().getURI().getRawQuery();
      httpResponse.setStatusCode(HttpStatus.FOUND);
      httpResponse.getHeaders().setLocation(URI.create(exchange.getRequest().getPath().value() + (query != null ? "?" + query : "")));
      return httpResponse.setComplete();
    }
    // prompt=login (seule valeur admise) : PSC redemande l'authentification malgré une session SSO du
    // navigateur, pour qu'un autre utilisateur puisse se connecter depuis le même navigateur
    if (prompt != null && !"login".equals(prompt)) {
      return Mono.error(new ValidationException("prompt : seule la valeur « login » est admise.", clientId, null));
    }
    if (appId != null && !appAuthService.isKnown(appId)) {
      return Mono.error(new ValidationException("Application inconnue : " + appId, clientId, null));
    }
    if (appId == null && postAuthRedirect != null && !appsCfg.sessionIdInRedirectAllowed()) {
      return Mono.error(
          new ValidationException("appId obligatoire : le retour avec proxy_session_id dans l'URL est désactivé.", clientId, null));
    }
    try {
      if (appId != null) {
        // Mode code à usage unique : l'application devra s'authentifier pour obtenir la session
        webSession.getAttributes().put(SessionAttributes.APP_ID, appId);
        webSession.getAttributes().put(SessionAttributes.STATE, state);
      }
      webSession.getAttributes().put(SessionAttributes.CLIENT_ID, clientId);
      webSession.getAttributes().put(SessionAttributes.REDIRECT_URI, redirectUri.toString());
      if (postAuthRedirect != null) {
        webSession.getAttributes().put(SessionAttributes.POST_AUTH_REDIRECT, postAuthRedirect);
      }
      URI authUri =
          authCodeService.buildAuthorizationCodeFlowURI(clientId, redirectUri, state, nonce, "login".equals(prompt));
      httpResponse.setStatusCode(HttpStatus.FOUND);
      httpResponse.getHeaders().setLocation(authUri);
    } catch (IOException | com.nimbusds.oauth2.sdk.ParseException e) {
      return Mono.error(new TechnicalFailure("Échec lors de la construction de l'URI d'autorisation", e));
    }
    return httpResponse.setComplete();
  }

  @GetMapping("/callback")
  public Mono<ResponseEntity<?>> callback(
      @RequestParam String code,
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData,
      WebSession webSession) {
    Callable<ResponseEntity<?>> sessionSupplier =
        () -> {
          try {
            String sessionId = webSession.getId();
            String clientId = webSession.getAttribute(SessionAttributes.CLIENT_ID);
            String redirectUriStr = webSession.getAttribute(SessionAttributes.REDIRECT_URI);
            if (clientId == null || redirectUriStr == null) {
              throw new UnauthorizedException("Missing authorization context in session. Please initiate the flow via /authorize.");
            }
            URI redirectUri = URI.create(redirectUriStr);
            PSCSession pscSession =
                authCodeService.handleAuthorizationCodeCallback(clientId, code, redirectUri);
            webSession.getAttributes().put(SessionAttributes.PSC_SESSION, pscSession);
            String nationalId = null;
            try {
              nationalId =
                  (String)
                      pscSession.idTokenAsJWT().getJWTClaimsSet().getClaim("SubjectNameID");
            } catch (java.text.ParseException | TechnicalFailure e) {
              LOGGER.debug("Could not extract SubjectNameID from id_token", e);
            }
            webSession.getAttributes().put(SessionAttributes.NATIONAL_ID, nationalId);
            BackendAuthentication backendAuth =
                backendAuthService.authenticate(pscSession, clientId);
            webSession.getAttributes().put(SessionAttributes.BACKEND_AUTH_ATTR, backendAuth);
            webSession.start();
            final Session session = new Session(sessionId, pscSession.getSessionState());
            webSession.getAttributes().put(SessionAttributes.PROXY_API_SESSION, session);
            if (nationalId != null) {
              traceSrv.record(
                  TraceType.CONNECT_SUCCESS,
                  TraceHelper.getSessionTraceData(webSession),
                  baseTraceData,
                  null);
            }
            String postAuthRedirect = webSession.getAttribute(SessionAttributes.POST_AUTH_REDIRECT);
            String appId = webSession.getAttribute(SessionAttributes.APP_ID);
            if (postAuthRedirect != null && appId != null) {
              // Code à usage unique au lieu de l'identifiant de session ; state renvoyé à l'application
              String codeAppli = exchangeCodes.create(appId, sessionId, session.sessionState(), nationalId);
              String state = webSession.getAttribute(SessionAttributes.STATE);
              URI postRedirectUri =
                  org.springframework.web.util.UriComponentsBuilder.fromUriString(postAuthRedirect)
                      .queryParam("code", codeAppli)
                      .queryParam("state", state)
                      .encode()
                      .build()
                      .toUri();
              LOGGER.debug("Retour vers l'application {} avec un code à usage unique", appId);
              return ResponseEntity.status(HttpStatus.FOUND).location(postRedirectUri).build();
            }
            if (postAuthRedirect != null) {
              StringBuilder redirectUrl = new StringBuilder(postAuthRedirect)
                  .append("?proxy_session_id=").append(sessionId)
                  .append("&session_state=").append(session.sessionState());
              if (nationalId != null) {
                redirectUrl.append("&national_id=").append(nationalId);
              }
              URI postRedirectUri = URI.create(redirectUrl.toString());
              return ResponseEntity.status(HttpStatus.FOUND).location(postRedirectUri).build();
            }
            return ResponseEntity.ok(session);
          } catch (RuntimeException re) {
            if (webSession != null) {
              webSession.invalidate().block();
            }
            throw re;
          }
        };
    return Mono.fromCallable(sessionSupplier);
  }

  /**
   * Renvoie la userinfo PSC de l'utilisateur de la session (données du professionnel, exercices,
   * activités), obtenue auprès de PSC avec l'access token de la session. Si l'access token a
   * expiré, PSC répond 401 : appeler <code>/refresh</code> puis réessayer.
   */
  @GetMapping("/userinfo")
  public Mono<ResponseEntity<?>> userinfo(WebSession webSession) {
    if (webSession == null || !webSession.isStarted()) {
      return Mono.error(new UnauthorizedException("Session ID not found."));
    }
    Callable<ResponseEntity<?>> userInfoSupplier =
        () -> {
          String clientId = webSession.getAttribute(SessionAttributes.CLIENT_ID);
          PSCSession pscSession = webSession.getAttribute(SessionAttributes.PSC_SESSION);
          if (clientId == null || pscSession == null) {
            throw new UnauthorizedException("No PSC session.");
          }
          try {
            return ResponseEntity.ok(authCodeService.fetchUserInfo(clientId, pscSession));
          } catch (AuthorizationCodeFlowService.UserInfoFailure e) {
            HttpStatus status =
                (e.getStatus() == 401 || e.getStatus() == 403)
                    ? HttpStatus.UNAUTHORIZED
                    : HttpStatus.BAD_GATEWAY;
            return ResponseEntity.status(status)
                .body(java.util.Map.of("error", e.getMessage()));
          } catch (IOException | com.nimbusds.oauth2.sdk.ParseException e) {
            throw new TechnicalFailure("Échec de l'appel userinfo PSC", e);
          }
        };
    return Mono.fromCallable(userInfoSupplier);
  }

  @PostMapping("/refresh")
  public Mono<Session> refresh(
      WebSession webSession,
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData) {
    if (webSession == null || !webSession.isStarted()) {
      return Mono.error(new UnauthorizedException("Session ID not found."));
    }
    Callable<Session> refreshSupplier =
        () -> {
          String clientId = webSession.getAttribute(SessionAttributes.CLIENT_ID);
          PSCSession pscSession = webSession.getAttribute(SessionAttributes.PSC_SESSION);
          PSCSession refreshedSession =
              authCodeService.refreshAccessToken(clientId, pscSession.getRefreshToken());
          webSession.getAttributes().put(SessionAttributes.PSC_SESSION, refreshedSession);
          BackendAuthentication backendAuth =
              backendAuthService.authenticate(refreshedSession, clientId);
          webSession.getAttributes().put(SessionAttributes.BACKEND_AUTH_ATTR, backendAuth);
          return webSession.getAttribute(SessionAttributes.PROXY_API_SESSION);
        };
    return Mono.fromCallable(refreshSupplier);
  }

  @DeleteMapping("/disconnect")
  public Mono<Void> disconnect(
      WebSession webSession,
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData) {
    
    if(webSession==null || !webSession.isStarted()) {
      return Mono.error(new UnauthorizedException("Session ID not found."));
    } else {
      this.traceSrv.record(
          TraceType.DISCONNECT,
          TraceHelper.getSessionTraceData(webSession),
          baseTraceData,
          null);
      Callable<Void> sessionDestroyer = () -> {
        Mono<Void> sessionEnd = webSession.invalidate();
        String clientId = webSession.getAttribute(SessionAttributes.CLIENT_ID);
        PSCSession pscSession = webSession.getAttribute(SessionAttributes.PSC_SESSION);
      
        this.cibaService.logout(pscSession, clientId);
        
        BackendAuthentication backendAuth = webSession.getAttribute(SessionAttributes.BACKEND_AUTH_ATTR);
        this.backendAuthService.wipe(backendAuth);
        
        return sessionEnd.block();
      };
      return Mono.fromCallable(sessionDestroyer);
    }
  }
}
