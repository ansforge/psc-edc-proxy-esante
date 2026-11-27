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

/**
 * Définitions des attributs de session.
 * 
 * @author edegenetais
 */
public final class SessionAttributes {

  public static final String PSC_SESSION = "psc_session";
  public static final String BACKEND_AUTH_ATTR = "backend_auth";
  public static final String CLIENT_ID = "client_id";
  public static final String NATIONAL_ID = "national_id";
  public static final String PROXY_API_SESSION = "proxy_api_session";
  public static final String REDIRECT_URI = "redirect_uri";
  public static final String POST_AUTH_REDIRECT = "post_auth_redirect";
  /** Application (mode code à usage unique) qui a lancé le flux Authorization Code. */
  public static final String APP_ID = "app_id";
  /** state OIDC reçu sur /authorize, renvoyé à l'application avec le code. */
  public static final String STATE = "state";
  private SessionAttributes(){}
}
