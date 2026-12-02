/*
 * Copyright 2026 Johns Hopkins University
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.eclipse.pass.loader.nihms.harvest;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import org.apache.commons.lang3.StringUtils;
import org.json.JSONObject;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Logs in to NIHMS with an eRA Commons account so that the institutional monitor can be downloaded.
 * <p>
 * NIHMS does not have its own sign-in form. The eRA Commons route listed on the NIHMS login page goes to the
 * NCBI sign-in, which hands the browser to the NIH Login page through a series of redirects and forms that a
 * browser submits with JavaScript. After the user name and password are posted, the same kind of hand-off leads
 * back to NIHMS with a session. This class follows that chain the way a browser does: redirects are followed
 * by the HTTP client, and each page that holds a form is answered by submitting the form. The only form that is
 * filled in is the one with a password field.
 * <p>
 * The login only works for an account that signs in with a user name and password alone. An account that needs
 * a second factor ends on a page this class cannot answer, and the login fails.
 */
@Service
public class NihmsLoginService {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsLoginService.class);

    /** Element of the NIHMS login page that holds the JSON map of sign-in routes. Its presence means logged out. */
    static final String LOGIN_ROUTES_ELEMENT_ID = "login-urls";

    /** Key of the eRA Commons route in the JSON map of sign-in routes. */
    static final String ERA_ROUTE_KEY = "era";

    /** Name of the user name field in the NIH Login form. */
    static final String USER_FIELD = "USER";

    private static final String ACTION_ATTRIBUTE = "action";

    private static final int MAX_HOPS = 25;

    private static final Pattern META_REFRESH_URL = Pattern.compile("(?i)url\\s*=\\s*['\"]?([^'\"]+)");

    private static final Pattern SCRIPT_LOCATION_URL =
        Pattern.compile("location(?:\\.href\\s*=|\\.(?:replace|assign)\\s*\\()\\s*['\"]([^'\"]+)['\"]");

    private final NihmsHttpClient httpClient;
    private final String loginUrl;
    private final String credentialFormAction;
    private final String user;
    private final String password;

    /**
     * @param httpClient           the client that keeps the session
     * @param loginUrl             URL of the NIHMS login page
     * @param credentialFormAction where the NIH Login form is posted when the form does not have an action. The
     *                             NIH Login page sets it with JavaScript. Resolved against the URL of the page.
     * @param user                 eRA Commons user name
     * @param password             eRA Commons password
     */
    public NihmsLoginService(NihmsHttpClient httpClient,
                             @Value("${nihmsetl.login.url}") String loginUrl,
                             @Value("${nihmsetl.login.form-action}") String credentialFormAction,
                             @Value("${nihmsetl.login.user}") String user,
                             @Value("${nihmsetl.login.password}") String password) {
        this.httpClient = httpClient;
        this.loginUrl = loginUrl;
        this.credentialFormAction = credentialFormAction;
        this.user = user;
        this.password = password;
    }

    /**
     * Start a new NIHMS session. When this returns, requests made with the {@link NihmsHttpClient} are
     * authenticated.
     *
     * @throws NihmsLoginException if the login does not end in a NIHMS session
     * @throws IOException         if NIHMS or one of the sign-in services cannot be reached
     */
    public void login() throws IOException {
        if (StringUtils.isBlank(user) || StringUtils.isBlank(password)) {
            throw new NihmsLoginException("The NIHMS login user and password must be configured");
        }
        httpClient.clearSession();

        HttpUrl nihms = HttpUrl.get(loginUrl);
        Page page = get(nihms);
        page = get(eraRoute(page));

        boolean credentialsSent = false;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            if (isLoggedIn(page, nihms)) {
                LOG.info("Logged in to NIHMS");
                return;
            }

            FormElement form = selectForm(page.document);
            if (form == null) {
                page = followRedirect(page);
            } else if (!isCredentialForm(form)) {
                page = submit(form, page);
            } else if (!credentialsSent) {
                credentialsSent = true;
                page = submitCredentials(form, page);
            } else {
                throw new NihmsLoginException("The NIHMS login user or password was not accepted at "
                    + describe(page));
            }
        }
        throw new NihmsLoginException("NIHMS login did not complete after " + MAX_HOPS + " pages");
    }

    /**
     * The login is complete when the sign-in services hand the browser back to NIHMS.
     */
    private static boolean isLoggedIn(Page page, HttpUrl nihms) {
        if (!page.url.host().equals(nihms.host())) {
            return false;
        }
        if (page.document.getElementById(LOGIN_ROUTES_ELEMENT_ID) != null) {
            throw new NihmsLoginException("NIHMS returned to its login page, the login did not complete");
        }
        return true;
    }

    private HttpUrl eraRoute(Page loginPage) {
        Element routes = loginPage.document.getElementById(LOGIN_ROUTES_ELEMENT_ID);
        if (routes == null) {
            throw new NihmsLoginException("The NIHMS login page does not list sign-in routes: "
                + describe(loginPage));
        }
        String route = new JSONObject(routes.data()).optString(ERA_ROUTE_KEY, null);
        HttpUrl url = route == null ? null : loginPage.url.resolve(route);
        if (url == null) {
            throw new NihmsLoginException("The NIHMS login page does not list an eRA Commons sign-in route");
        }
        return url;
    }

    /**
     * The form with a password field if there is one, otherwise the first form of the page.
     */
    private static FormElement selectForm(Document document) {
        List<FormElement> forms = document.forms();
        return forms.stream().filter(NihmsLoginService::isCredentialForm).findFirst()
            .orElse(forms.isEmpty() ? null : forms.get(0));
    }

    private static boolean isCredentialForm(FormElement form) {
        return form.selectFirst("input[type=password]") != null;
    }

    private Page submitCredentials(FormElement form, Page page) throws IOException {
        Element userField = form.selectFirst("input[name=" + USER_FIELD + "]");
        if (userField == null) {
            userField = form.selectFirst("input[type=text], input[type=email], input:not([type])");
        }
        if (userField == null) {
            throw new NihmsLoginException("No user name field in the sign-in form at " + describe(page));
        }
        userField.val(user);
        form.selectFirst("input[type=password]").val(password);
        if (!form.hasAttr(ACTION_ATTRIBUTE)) {
            form.attr(ACTION_ATTRIBUTE, credentialFormAction);
        }
        LOG.info("Sending NIHMS login credentials to {}", page.url.host());
        return submit(form, page);
    }

    private Page submit(FormElement form, Page page) throws IOException {
        HttpUrl target = page.url;
        String action = form.attr(ACTION_ATTRIBUTE);
        if (StringUtils.isNotBlank(action)) {
            target = page.url.resolve(action);
            if (target == null) {
                throw new NihmsLoginException("Cannot follow the form at " + describe(page));
            }
        }
        List<Connection.KeyVal> data = form.formData();

        Request.Builder request = new Request.Builder();
        if ("post".equals(form.attr("method").toLowerCase(Locale.ROOT))) {
            FormBody.Builder body = new FormBody.Builder();
            data.forEach(field -> body.add(field.key(), field.value()));
            request.url(target).post(body.build());
        } else {
            HttpUrl.Builder url = target.newBuilder();
            data.forEach(field -> url.addQueryParameter(field.key(), field.value()));
            request.url(url.build());
        }
        return execute(request.header("Referer", page.url.toString()).build());
    }

    private Page followRedirect(Page page) throws IOException {
        HttpUrl next = scriptedRedirect(page);
        if (next == null) {
            throw new NihmsLoginException("Unexpected page during NIHMS login: " + describe(page));
        }
        return get(next);
    }

    /**
     * Where a page without a form sends the browser: a meta refresh, the link a page offers to browsers without
     * JavaScript, or a location set by a script. NCBI ends its sign-in with a page of the last two kinds.
     */
    private static HttpUrl scriptedRedirect(Page page) {
        Element meta = page.document.selectFirst("meta[http-equiv=refresh]");
        if (meta != null) {
            Matcher matcher = META_REFRESH_URL.matcher(meta.attr("content"));
            if (matcher.find()) {
                return page.url.resolve(matcher.group(1).trim());
            }
        }
        Element link = page.document.selectFirst("noscript a[href]");
        if (link != null) {
            return page.url.resolve(link.attr("href"));
        }
        for (Element script : page.document.select("script")) {
            Matcher matcher = SCRIPT_LOCATION_URL.matcher(script.data());
            if (matcher.find()) {
                return page.url.resolve(matcher.group(1));
            }
        }
        return null;
    }

    private Page get(HttpUrl url) throws IOException {
        return execute(new Request.Builder().url(url).build());
    }

    private Page execute(Request request) throws IOException {
        try (Response response = httpClient.client().newCall(request).execute()) {
            HttpUrl url = response.request().url();
            if (!response.isSuccessful()) {
                throw new NihmsLoginException(String.format("NIHMS login failed with HTTP status %d at %s%s",
                    response.code(), url.host(), url.encodedPath()));
            }
            // jsoup works out the character set from the page when none is given
            Document document = Jsoup.parse(response.body().byteStream(), null, url.toString());
            return new Page(url, document);
        }
    }

    /**
     * Host, path and title only. The query string of a sign-in page may hold tokens and is never logged.
     */
    private static String describe(Page page) {
        return String.format("%s%s (\"%s\")", page.url.host(), page.url.encodedPath(), page.document.title());
    }

    private record Page(HttpUrl url, Document document) {
    }

}
