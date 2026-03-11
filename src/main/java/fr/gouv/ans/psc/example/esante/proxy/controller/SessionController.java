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
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.Callable;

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

  public SessionController(
      @Autowired PSCSessionService cibaService,
      @Autowired AuthorizationCodeFlowService authCodeService,
      @Autowired BackendAuthenticationService backendAuthService,
      @Autowired TraceService traceSrv
  ) {
    this.cibaService = cibaService;
    this.authCodeService = authCodeService;
    this.backendAuthService = backendAuthService;
    this.traceSrv = traceSrv;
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
            String sessionId = webSession.getId();
            webSession.getAttributes().put(SessionAttributes.CLIENT_ID, connection.clientId());
            webSession.getAttributes().put(SessionAttributes.NATIONAL_ID, connection.nationalId());
            PSCSession pscSession =
                this.cibaService.cibaAuthentication(
                    connection.bindingMessage(),
                    connection.nationalId(),
                    connection.clientId(),
                    connection.channel());
            webSession.getAttributes().put(SessionAttributes.PSC_SESSION, pscSession);

            BackendAuthentication backendAuth =
                this.backendAuthService.authenticate(pscSession, connection.clientId());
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
      @RequestAttribute(name = TraceHelper.BASE_TRACE_DATA_ATTR) BaseTraceData baseTraceData,
      WebSession webSession,
      ServerHttpResponse httpResponse) {
    try {
      webSession.getAttributes().put(SessionAttributes.CLIENT_ID, clientId);
      webSession.getAttributes().put(SessionAttributes.REDIRECT_URI, redirectUri.toString());
      if (postAuthRedirect != null) {
        webSession.getAttributes().put(SessionAttributes.POST_AUTH_REDIRECT, postAuthRedirect);
      }
      URI authUri = authCodeService.buildAuthorizationCodeFlowURI(clientId, redirectUri, state, nonce);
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
